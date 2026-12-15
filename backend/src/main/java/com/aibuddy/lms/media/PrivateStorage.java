package com.aibuddy.lms.media;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CORSConfiguration;
import software.amazon.awssdk.services.s3.model.CORSRule;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Component
public class PrivateStorage {
    private final String endpoint;
    private final String signingEndpoint;
    private final String bucket;
    private final String accessKey;
    private final String secretKey;
    private final String region;
    private final boolean createLocal;
    private final String webOrigin;
    private S3Client client;
    private S3Presigner signer;

    PrivateStorage(@Value("${ai-buddy.media.endpoint:}") String endpoint,
                   @Value("${ai-buddy.media.signing-endpoint:}") String signingEndpoint,
                   @Value("${ai-buddy.media.bucket:}") String bucket,
                   @Value("${ai-buddy.media.access-key:}") String accessKey,
                   @Value("${ai-buddy.media.secret-key:}") String secretKey,
                   @Value("${ai-buddy.media.region:}") String region,
                   @Value("${ai-buddy.media.create-local-bucket:false}") boolean createLocal,
                   @Value("${ai-buddy.identity.web-origin:}") String webOrigin) {
        this.endpoint = endpoint;
        this.signingEndpoint = signingEndpoint;
        this.bucket = bucket;
        this.accessKey = accessKey;
        this.secretKey = secretKey;
        this.region = region;
        this.createLocal = createLocal;
        this.webOrigin = webOrigin;
    }

    public String uploadUrl(String key, String type) {
        connect();
        return signer.presignPutObject(request -> request.signatureDuration(Duration.ofMinutes(10))
                .putObjectRequest(object -> object.bucket(bucket).key(key).contentType(type))).url().toString();
    }

    public String readUrl(String key) {
        connect();
        return signer.presignGetObject(request -> request.signatureDuration(Duration.ofMinutes(3))
                .getObjectRequest(GetObjectRequest.builder().bucket(bucket).key(key).build())).url().toString();
    }

    public String submissionUrl(String key) {
        return submissionUrl(key, "submission.pdf");
    }

    public String submissionUrl(String key, String fileName) {
        if (!fileName.matches("[a-z]+\\.pdf")) throw new IllegalArgumentException("Unsupported download name.");
        connect();
        return signer.presignGetObject(request -> request.signatureDuration(Duration.ofMinutes(3))
                .getObjectRequest(object -> object.bucket(bucket).key(key)
                        .responseContentType("application/octet-stream")
                        .responseContentDisposition("attachment; filename=" + fileName))).url().toString();
    }

    public HeadObjectResponse inspect(String key) {
        connect();
        try {
            return client.headObject(request -> request.bucket(bucket).key(key));
        } catch (S3Exception error) {
            if (error.statusCode() == 404) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Upload the complete file before continuing.");
            }
            throw unavailable();
        }
    }

    public byte[] readSmallPdf(String key) {
        connect();
        int limit = 8 * 1024 * 1024;
        try (var response = client.getObject(request -> request.bucket(bucket).key(key))) {
            if (response.response().contentLength() > limit) throw unavailable();
            byte[] pdf = response.readNBytes(limit + 1);
            if (pdf.length > limit) throw unavailable();
            return pdf;
        } catch (S3Exception error) {
            if (error.statusCode() == 404) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND,"The issued certificate file is unavailable.");
            }
            throw unavailable();
        } catch (IOException error) {
            throw unavailable();
        }
    }

    void download(String key, Path destination, long expectedBytes) throws IOException {
        connect();
        try (var response = client.getObject(request -> request.bucket(bucket).key(key));
             var output = Files.newOutputStream(destination)) {
            if (response.response().contentLength() != expectedBytes) throw new IOException("Storage size mismatch.");
            long copied = 0;
            byte[] buffer = new byte[65536];
            int read;
            while ((read = response.read(buffer)) >= 0) {
                copied += read;
                if (copied > expectedBytes) throw new IOException("Storage size mismatch.");
                output.write(buffer, 0, read);
            }
            if (copied != expectedBytes) throw new IOException("Storage size mismatch.");
        }
    }

    public void store(String key, String type, Path source) {
        connect();
        client.putObject(PutObjectRequest.builder().bucket(bucket).key(key).contentType(type).build(),
                RequestBody.fromFile(source));
    }

    public void store(String key, String type, byte[] data) {
        connect();
        client.putObject(PutObjectRequest.builder().bucket(bucket).key(key).contentType(type).build(),
                RequestBody.fromBytes(data));
    }

    private synchronized void connect() {
        if (signer != null) return;
        if (bucket.isBlank()) throw unavailable();
        if (endpoint.isBlank()) {
            if (region.isBlank() || createLocal || !accessKey.isBlank() || !secretKey.isBlank() || !signingEndpoint.isBlank()) throw unavailable();
            // With no custom endpoint, use regional AWS S3 and the SDK's default credential chain.
            var awsRegion = Region.of(region);
            var fresh = S3Client.builder().region(awsRegion)
                    .overrideConfiguration(settings -> settings.apiCallTimeout(Duration.ofMinutes(3))).build();
            try {
                signer = S3Presigner.builder().region(awsRegion).build();
                client = fresh;
            } catch (RuntimeException error) {
                fresh.close();
                throw unavailable();
            }
            return;
        }
        if (accessKey.isBlank() || secretKey.isBlank()) throw unavailable();
        var uri = URI.create(endpoint);
        var signerUri = signingEndpoint.isBlank() ? uri : URI.create(signingEndpoint);
        if (!signingEndpoint.isBlank() && (!"https".equals(signerUri.getScheme()) || signerUri.getHost() == null
                || signerUri.getUserInfo() != null || signerUri.getRawQuery() != null || signerUri.getRawFragment() != null
                || !(signerUri.getPath().isEmpty() || "/".equals(signerUri.getPath())))) throw unavailable();
        if (createLocal && !("127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost()))) {
            throw unavailable();
        }
        var credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey));
        var pathStyle = S3Configuration.builder().pathStyleAccessEnabled(true).build();
        var fresh = S3Client.builder().endpointOverride(uri).region(Region.US_EAST_1)
                .credentialsProvider(credentials).serviceConfiguration(pathStyle)
                .overrideConfiguration(settings -> settings.apiCallTimeout(Duration.ofMinutes(3))).build();
        try {
            if (createLocal) {
                try {
                    fresh.headBucket(request -> request.bucket(bucket));
                } catch (S3Exception error) {
                    if (error.statusCode() != 404) throw error;
                    fresh.createBucket(request -> request.bucket(bucket));
                }
                if (!webOrigin.isBlank()) {
                    fresh.putBucketCors(request -> request.bucket(bucket).corsConfiguration(CORSConfiguration.builder()
                            .corsRules(CORSRule.builder().allowedOrigins(List.of(webOrigin))
                                    .allowedMethods("PUT", "GET", "HEAD").allowedHeaders("*").build()).build()));
                }
            }
            signer = S3Presigner.builder().endpointOverride(signerUri).region(Region.US_EAST_1)
                    .credentialsProvider(credentials).serviceConfiguration(pathStyle).build();
            client = fresh;
        } catch (RuntimeException error) {
            fresh.close();
            throw unavailable();
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Private storage is not available.");
    }

    @PreDestroy
    synchronized void shutdown() {
        if (signer != null) signer.close();
        if (client != null) client.close();
    }
}
