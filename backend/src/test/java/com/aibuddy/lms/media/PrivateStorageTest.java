package com.aibuddy.lms.media;

import java.net.URI;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PrivateStorageTest {
    @Test
    void nativeS3SignsForTheConfiguredRegionWithTemporaryCredentials() {
        var fixture = Map.of("aws.accessKeyId", "offline-fixture", "aws.secretAccessKey", "offline-fixture-secret",
                "aws.sessionToken", "offline-fixture-session");
        var previous = new java.util.HashMap<String, String>();
        fixture.forEach((key, value) -> previous.put(key, System.setProperty(key, value)));
        var storage = new PrivateStorage("", "", "ai-buddy-test", "", "", "ap-south-1", false, "");
        try {
            var upload = URI.create(storage.uploadUrl("source/fixture.mp4", "video/mp4"));
            var read = URI.create(storage.readUrl("playback/fixture.mp4"));
            assertThat(upload.getHost()).isEqualTo("ai-buddy-test.s3.ap-south-1.amazonaws.com");
            assertThat(upload.getQuery()).contains("/ap-south-1/s3/", "X-Amz-Security-Token=", "X-Amz-Expires=600");
            assertThat(read.getScheme()).isEqualTo("https");
            assertThat(read.getQuery()).contains("X-Amz-Expires=180");
        } finally {
            storage.shutdown();
            previous.forEach((key, value) -> {
                if (value == null) System.clearProperty(key);
                else System.setProperty(key, value);
            });
        }
    }

    @Test
    void nativeS3DoesNotAcceptLocalBucketCreationOrLegacyStaticKeys() {
        var createLocal = new PrivateStorage("", "", "ai-buddy-test", "", "", "ap-south-1", true, "");
        var legacyKeys = new PrivateStorage("", "", "ai-buddy-test", "fixture", "fixture", "ap-south-1", false, "");
        assertThatThrownBy(() -> createLocal.readUrl("fixture")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> legacyKeys.readUrl("fixture")).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void compatibleStorageSignsForThePrivateHttpsProxyWithoutCallingTheInternalEndpoint() {
        var storage = new PrivateStorage("http://127.0.0.1:8333", "https://127.0.0.1:9443", "ai-buddy-test",
                "fixture", "fixture", "", false, "");
        try {
            var upload = URI.create(storage.uploadUrl("source/fixture.mp4", "video/mp4"));
            assertThat(upload.getScheme()).isEqualTo("https");
            assertThat(upload.getPort()).isEqualTo(9443);
            assertThat(upload.getPath()).isEqualTo("/ai-buddy-test/source/fixture.mp4");
        } finally {
            storage.shutdown();
        }
    }
}
