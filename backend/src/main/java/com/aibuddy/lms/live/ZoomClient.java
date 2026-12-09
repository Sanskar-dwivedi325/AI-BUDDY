package com.aibuddy.lms.live;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
class ZoomClient {
    record Meeting(String id, String join) {}

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build();
    private final ObjectMapper json;
    private final String account;
    private final String clientId;
    private final String clientSecret;

    ZoomClient(ObjectMapper json, @Value("${ai-buddy.zoom.account-id:}") String account,
               @Value("${ai-buddy.zoom.client-id:}") String clientId,
               @Value("${ai-buddy.zoom.client-secret:}") String clientSecret) {
        this.json = json;
        this.account = account;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    Meeting schedule(String host, String title, Instant start, int duration, boolean record) {
        var request = Map.of("topic", title, "type", 2, "start_time", start.toString(),
                "duration", duration, "timezone", "UTC", "settings",
                Map.of("auto_recording", record ? "cloud" : "none", "waiting_room", true));
        JsonNode response = send(HttpRequest.newBuilder(URI.create("https://api.zoom.us/v2/users/"
                        + encode(host) + "/meetings")).header("Authorization", "Bearer " + token())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(request))));
        String id = response.path("id").asString();
        String join = response.path("join_url").asString();
        if (!id.matches("[0-9]{5,24}") || !validJoin(join)) throw failure("Zoom returned invalid meeting details.");
        return new Meeting(id, join);
    }

    long downloadRecording(String uuid, Path destination, long maximum) throws IOException, InterruptedException {
        if (uuid.isBlank() || uuid.length() > 200) throw new IOException("Invalid Zoom meeting instance.");
        String path = encode(uuid);
        if (uuid.startsWith("/") || uuid.contains("//")) path = encode(path);
        String auth = "Bearer " + token();
        var response = send(HttpRequest.newBuilder(URI.create("https://api.zoom.us/v2/meetings/" + path + "/recordings"))
                .header("Authorization",auth).GET());
        JsonNode selected = null;
        long largest = 0;
        for (JsonNode file : response.path("recording_files")) {
            long size = file.path("file_size").asLong();
            if (file.path("file_type").asString().equalsIgnoreCase("MP4") && size > largest && size <= maximum
                    && validZoomHost(file.path("download_url").asString())) {
                selected = file;
                largest = size;
            }
        }
        if (selected == null) throw new IOException("No usable Zoom recording yet.");
        URI url = URI.create(selected.path("download_url").asString());
        var request=HttpRequest.newBuilder(url).timeout(Duration.ofMinutes(2)).header("Authorization",auth).GET().build();
        var download=client.send(request,HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream input=download.body(); var output=Files.newOutputStream(destination)) {
            if (download.statusCode()!=200) throw new IOException("Zoom recording download not available.");
            long copied=0;
            byte[] buffer=new byte[65536];
            int count;
            while ((count=input.read(buffer))>=0) {
                copied+=count;
                if (copied>largest) throw new IOException("Unexpected recording size.");
                output.write(buffer,0,count);
            }
            if (copied!=largest) throw new IOException("Incomplete recording.");
            return copied;
        }
    }

    String hostAccess(String meetingId) {
        if (!meetingId.matches("[0-9]{5,24}")) throw failure("Invalid Zoom meeting identity.");
        String start = send(HttpRequest.newBuilder(URI.create("https://api.zoom.us/v2/meetings/" + meetingId))
                .header("Authorization", "Bearer " + token()).GET()).path("start_url").asString();
        if (!validZoomHost(start)) throw failure("Zoom did not return a host link.");
        return start;
    }

    static boolean validJoin(String url) {
        if (!validZoomHost(url)) return false;
        return URI.create(url).getPath().matches("/j/[0-9]{5,24}/?");
    }

    private static boolean validZoomHost(String url) {
        if (url == null || url.length() > 2048) return false;
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            return "https".equals(uri.getScheme()) && host != null && uri.getUserInfo() == null
                    && (host.equalsIgnoreCase("zoom.us") || host.toLowerCase(java.util.Locale.ROOT).endsWith(".zoom.us"))
                    && (uri.getPort() == -1 || uri.getPort() == 443);
        } catch (IllegalArgumentException error) {
            return false;
        }
    }

    private String token() {
        if (account.isBlank() || clientId.isBlank() || clientSecret.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Zoom is not configured.");
        }
        String auth = Base64.getEncoder().encodeToString((clientId + ":" + clientSecret)
                .getBytes(StandardCharsets.UTF_8));
        String token = send(HttpRequest.newBuilder(URI.create("https://zoom.us/oauth/token?grant_type=account_credentials"
                        + "&account_id=" + encode(account))).header("Authorization", "Basic " + auth)
                .POST(HttpRequest.BodyPublishers.noBody())).path("access_token").asString();
        if (token.isBlank()) throw failure("Zoom authentication failed.");
        return token;
    }

    private JsonNode send(HttpRequest.Builder request) {
        try {
            var response = client.send(request.timeout(Duration.ofSeconds(12)).build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) throw failure("Zoom rejected the operation.");
            return json.readTree(response.body());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw failure("Zoom request was interrupted.");
        } catch (IOException | tools.jackson.core.JacksonException error) {
            throw failure("Zoom is temporarily unavailable.");
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static ResponseStatusException failure(String text) {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, text);
    }

    @PreDestroy
    void stop() {
        client.close();
    }
}
