package com.aibuddy.lms.identity;

import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.aibuddy.lms.identity.IdentitySecurity.SessionIdentity;
import com.aibuddy.lms.identity.IdentityStore.ContactProfile;

@RestController
@ConditionalOnWebApplication
@RequestMapping("/api/v1/auth/profile")
class ProfileController {
    private static final int MAX_PHOTO_BYTES = 2 * 1024 * 1024;
    private static final int MAX_PHOTO_DIMENSION = 4096;
    private static final int AVATAR_DIMENSION = 384;

    record ProfileForm(@NotBlank @Size(max = 120) String name,
                       @Pattern(regexp = "(?:\\+?[0-9][0-9 ()-]{2,31})?") @Size(max = 32) String phone,
                       @Email @Size(max = 254) String contactEmail,
                       MultipartFile photo, Boolean removePhoto) {}

    private final IdentityStore store;

    ProfileController(IdentityStore store) {
        this.store = store;
    }

    @GetMapping
    ResponseEntity<ContactProfile> profile(@AuthenticationPrincipal SessionIdentity active) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(store.contactProfile(active.id(),
                active.generation()).orElseThrow(ProfileController::revoked));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<ContactProfile> update(@AuthenticationPrincipal SessionIdentity active,
                                          @Valid @ModelAttribute ProfileForm form) {
        boolean remove = Boolean.TRUE.equals(form.removePhoto());
        byte[] photo = form.photo() == null || form.photo().isEmpty() ? null : avatar(form.photo());
        if (remove && photo != null) {
            throw new IdentityProblem(HttpStatus.BAD_REQUEST, "PROFILE_PHOTO_CONFLICT",
                    "Choose either a new photo or remove the current one.");
        }
        if (!store.updateContactProfile(active.id(), active.generation(), form.name().strip(),
                optional(form.phone()), optional(form.contactEmail()), photo, remove)) {
            throw revoked();
        }
        return profile(active);
    }

    @GetMapping(path = "/photo", produces = MediaType.IMAGE_JPEG_VALUE)
    ResponseEntity<byte[]> photo(@AuthenticationPrincipal SessionIdentity active) {
        return store.profilePhoto(active.id(), active.generation())
                .map(bytes -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .contentType(MediaType.IMAGE_JPEG).body(bytes))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private static String optional(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static IdentityProblem revoked() {
        return new IdentityProblem(HttpStatus.UNAUTHORIZED, "SESSION_REVOKED", "Sign in again.");
    }

    private static byte[] avatar(MultipartFile photo) {
        if (photo.getSize() > MAX_PHOTO_BYTES) throw invalidPhoto();
        try (var input = photo.getInputStream(); var stream = new MemoryCacheImageInputStream(input)) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw invalidPhoto();
            var reader = readers.next();
            try {
                var format = reader.getFormatName();
                if (!format.equalsIgnoreCase("JPEG") && !format.equalsIgnoreCase("PNG")) throw invalidPhoto();
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || Math.max(width, height) > MAX_PHOTO_DIMENSION) throw invalidPhoto();
                int subsample = Math.max(1, Math.max(width, height) / (AVATAR_DIMENSION * 2));
                var parameters = reader.getDefaultReadParam();
                parameters.setSourceSubsampling(subsample, subsample, 0, 0);
                var source = reader.read(0, parameters);
                double scale = Math.min(1.0, (double) AVATAR_DIMENSION / Math.max(width, height));
                var image = new BufferedImage(Math.max(1, (int) Math.round(width * scale)),
                        Math.max(1, (int) Math.round(height * scale)), BufferedImage.TYPE_INT_RGB);
                var graphics = image.createGraphics();
                try {
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    graphics.drawImage(source, 0, 0, image.getWidth(), image.getHeight(), Color.WHITE, null);
                } finally {
                    graphics.dispose();
                }
                var output = new ByteArrayOutputStream();
                if (!ImageIO.write(image, "JPEG", output)) throw invalidPhoto();
                return output.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException ex) {
            throw invalidPhoto();
        }
    }

    private static IdentityProblem invalidPhoto() {
        return new IdentityProblem(HttpStatus.BAD_REQUEST, "INVALID_PROFILE_PHOTO",
                "Choose a JPEG or PNG under 2 MB and no larger than 4096 pixels per side.");
    }
}
