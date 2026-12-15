package com.aibuddy.lms.identity;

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
import com.aibuddy.lms.media.JpegImages;
import com.aibuddy.lms.identity.IdentityStore.ContactProfile;

@RestController
@ConditionalOnWebApplication
@RequestMapping("/api/v1/auth/profile")
class ProfileController {
    private static final int AVATAR_DIMENSION = 384;

    record ProfileForm(@NotBlank @Size(max = 120) String name,
                       @Size(max = 32) String phone, @Pattern(regexp = "[A-Z]{2}|") String phoneCountry,
                       @Email @Pattern(regexp = IdentityRules.DOTTED_EMAIL) @Size(max = 254) String contactEmail,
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
        var previous = store.contactProfile(active.id(), active.generation()).orElseThrow(ProfileController::revoked);
        if (!store.updateContactProfile(active.id(), active.generation(), form.name().strip(),
                ProfileContact.phone(form.phone(), form.phoneCountry(), previous.phone()),
                optional(form.contactEmail()), photo, remove)) {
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
        try {
            return JpegImages.resize(photo, AVATAR_DIMENSION);
        } catch (IllegalArgumentException invalid) {
            throw invalidPhoto();
        }
    }

    private static IdentityProblem invalidPhoto() {
        return new IdentityProblem(HttpStatus.BAD_REQUEST, "INVALID_PROFILE_PHOTO",
                "Choose a JPEG or PNG under 2 MB and no larger than 4096 pixels per side.");
    }
}
