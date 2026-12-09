package com.aibuddy.lms.media;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile("media-worker")
class MediaWorker {
    private static final Logger LOG = LoggerFactory.getLogger(MediaWorker.class);
    private record Job(long id, String key, long size) {}

    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final PrivateStorage storage;
    private final String scanner;
    private final String ffmpeg;

    MediaWorker(JdbcClient db, TransactionTemplate tx, PrivateStorage storage,
                @Value("${ai-buddy.media.scanner:clamscan}") String scanner,
                @Value("${ai-buddy.media.ffmpeg:ffmpeg}") String ffmpeg) {
        this.db = db;
        this.tx = tx;
        this.storage = storage;
        this.scanner = scanner;
        this.ffmpeg = ffmpeg;
    }

    @Scheduled(fixedDelay = 2500)
    void processNext() {
        var job = tx.execute(status -> {
            db.sql("""
                    UPDATE media_uploads SET status='FAILED',failure_code='WORKER_TIMEOUT',finished_at=CURRENT_TIMESTAMP(6)
                    WHERE status='PROCESSING' AND started_at < TIMESTAMPADD(MINUTE,-20,CURRENT_TIMESTAMP(6))
                    """).update();
            var claimed = db.sql("""
                    SELECT id,source_key,byte_count FROM media_uploads WHERE status='QUEUED'
                    ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED
                    """).query((row, index) -> new Job(row.getLong(1), row.getString(2), row.getLong(3))).optional();
            claimed.ifPresent(item -> db.sql("""
                    UPDATE media_uploads SET status='PROCESSING',started_at=CURRENT_TIMESTAMP(6) WHERE id=?
                    """).param(item.id()).update());
            return claimed;
        });
        if (job != null) job.ifPresent(this::process);
    }

    private void process(Job job) {
        Path temp = null;
        try {
            temp = Files.createTempDirectory("ai-buddy-media-");
            Path input = temp.resolve("input.mov");
            Path output = temp.resolve("playback.mp4");
            Path thumbnail = temp.resolve("poster.jpg");
            storage.download(job.key(), input, job.size());
            run(List.of(scanner, "--no-summary", "--", input.toString()), 180);
            run(List.of(ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error", "-protocol_whitelist", "file,pipe",
                    "-f", "mov", "-i", input.toString(), "-map", "0:v:0", "-map", "0:a:0?", "-map_metadata", "-1",
                    "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", "-vf",
                    "scale=-2:min(720\\,max(2\\,trunc(ih/2)*2))",
                    "-c:a", "aac", "-movflags", "+faststart", "-fs", "350M", output.toString()), 600);
            if (Files.size(output) <= 0 || Files.size(output) >= 350_000_000L) throw new IOException("Invalid output size");
            run(List.of(ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error", "-protocol_whitelist", "file,pipe",
                    "-i",output.toString(),"-frames:v","1","-vf","scale=480:-2",thumbnail.toString()),60);
            String key = "playback/" + UUID.randomUUID() + ".mp4";
            String poster = "posters/" + UUID.randomUUID() + ".jpg";
            storage.store(key, "video/mp4", output);
            storage.store(poster, "image/jpeg", thumbnail);
            db.sql("""
                    UPDATE media_uploads SET status='READY',playback_key=?,thumbnail_key=?,finished_at=CURRENT_TIMESTAMP(6)
                    WHERE id=? AND status='PROCESSING'
                    """).params(key, poster, job.id()).update();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            failed(job.id());
        } catch (IOException | RuntimeException error) {
            failed(job.id());
            LOG.warn("Processing failed for media job {} ({})", job.id(), error.getClass().getSimpleName());
        } finally {
            if (temp != null) {
                remove(temp.resolve("input.mov"));
                remove(temp.resolve("playback.mp4"));
                remove(temp.resolve("poster.jpg"));
                remove(temp);
            }
        }
    }

    private void failed(long id) {
        db.sql("""
                UPDATE media_uploads SET status='FAILED',failure_code='VALIDATION_OR_PROCESSING_FAILED',
                    finished_at=CURRENT_TIMESTAMP(6) WHERE id=? AND status='PROCESSING'
                """).param(id).update();
    }

    private static void run(List<String> command, long seconds) throws IOException, InterruptedException {
        var process = new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!process.waitFor(seconds, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new IOException("Media validation or conversion failed.");
            }
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    private static void remove(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException error) {
            LOG.warn("Could not remove a temporary media file.");
        }
    }
}
