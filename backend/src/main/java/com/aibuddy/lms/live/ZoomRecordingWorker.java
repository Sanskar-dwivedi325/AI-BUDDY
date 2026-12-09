package com.aibuddy.lms.live;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import com.aibuddy.lms.media.Lessons;
import com.aibuddy.lms.media.PrivateStorage;

@Component
@Profile("media-worker")
class ZoomRecordingWorker {
    private record Job(long id,long lecture,long course,long teacher,String instance,String title,int attempt) {}
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final ZoomClient zoom;
    private final PrivateStorage storage;
    private final Lessons lessons;

    ZoomRecordingWorker(JdbcClient db,TransactionTemplate tx,ZoomClient zoom,PrivateStorage storage,Lessons lessons) {
        this.db=db;
        this.tx=tx;
        this.zoom=zoom;
        this.storage=storage;
        this.lessons=lessons;
    }

    @Scheduled(fixedDelay=15000)
    void fetch() {
        var claimed=tx.execute(status->{
            db.sql("""
                    UPDATE zoom_recording_jobs SET state=IF(attempts>=5,'FAILED','QUEUED'),next_attempt=CURRENT_TIMESTAMP(6)
                    WHERE state='FETCHING' AND started_at<TIMESTAMPADD(MINUTE,-20,CURRENT_TIMESTAMP(6))
                    """).update();
            var next=db.sql("""
                    SELECT j.id,j.lecture_id,l.course_id,l.teacher_id,j.meeting_instance,l.title,j.attempts
                    FROM zoom_recording_jobs j JOIN live_lectures l ON l.id=j.lecture_id
                    WHERE j.state='QUEUED' AND j.next_attempt<=CURRENT_TIMESTAMP(6) AND l.status<>'CANCELLED'
                    ORDER BY j.next_attempt,j.id LIMIT 1 FOR UPDATE SKIP LOCKED
                    """).query((row,index)->new Job(row.getLong(1),row.getLong(2),row.getLong(3),row.getLong(4),
                    row.getString(5),row.getString(6),row.getInt(7)+1)).optional();
            next.ifPresent(job->db.sql("""
                    UPDATE zoom_recording_jobs SET state='FETCHING',attempts=?,started_at=CURRENT_TIMESTAMP(6)
                    WHERE id=?
                    """).params(job.attempt(),job.id()).update());
            return next;
        });
        if (claimed!=null) claimed.ifPresent(this::importFile);
    }

    private void importFile(Job job) {
        Path path=null;
        try {
            path=Files.createTempFile("ai-buddy-zoom-", ".mp4");
            long size=zoom.downloadRecording(job.instance(),path,250L*1024*1024);
            String key="source/"+UUID.randomUUID();
            storage.store(key,"video/mp4",path);
            tx.executeWithoutResult(status->{
                int attempt=db.sql("SELECT attempts FROM zoom_recording_jobs WHERE id=? AND state='FETCHING' FOR UPDATE")
                        .param(job.id()).query(Integer.class).optional().orElse(0);
                if (attempt!=job.attempt()) return;
                long lesson=lessons.queueProviderRecording(job.course(),job.lecture(),job.teacher(),job.title(),key,size);
                db.sql("UPDATE zoom_recording_jobs SET state='IMPORTED',lesson_id=? WHERE id=?")
                        .params(lesson,job.id()).update();
            });
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            retry(job);
        } catch (IOException | RuntimeException error) {
            retry(job);
        } finally {
            if (path!=null) try { Files.deleteIfExists(path); } catch (IOException ignored) { /* isolated worker temp */ }
        }
    }

    private void retry(Job job) {
        db.sql("""
                UPDATE zoom_recording_jobs SET state=IF(attempts>=5,'FAILED','QUEUED'),
                    next_attempt=TIMESTAMPADD(MINUTE,2*attempts,CURRENT_TIMESTAMP(6))
                WHERE id=? AND state='FETCHING' AND attempts=?
                """).params(job.id(),job.attempt()).update();
    }
}
