package com.aibuddy.lms.assessment;

import java.sql.Types;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.aibuddy.lms.identity.IdentitySecurity.SessionIdentity;
import com.aibuddy.lms.media.JpegImages;

@Service
class SavedCertificateSignatures {
    private static final String OWNER = "id=? AND auth_version=? AND status='ACTIVE' AND role IN ('ADMIN','TEACHER')";
    private final JdbcClient db;

    SavedCertificateSignatures(JdbcClient db) { this.db=db; }

    boolean exists(SessionIdentity actor) {
        return db.sql("SELECT certificate_signature IS NOT NULL FROM users WHERE " + OWNER)
                .params(actor.id(),actor.generation()).query(Boolean.class).optional().orElse(false);
    }

    Optional<byte[]> find(SessionIdentity actor) {
        return db.sql("SELECT certificate_signature FROM users WHERE certificate_signature IS NOT NULL AND " + OWNER)
                .params(actor.id(),actor.generation()).query((row,index) -> row.getBytes(1)).optional();
    }

    void save(SessionIdentity actor,byte[] png) {
        if (db.sql("UPDATE users SET certificate_signature=? WHERE " + OWNER)
                .param(1,png,Types.BLOB).param(2,actor.id()).param(3,actor.generation()).update()!=1) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Sign in again to manage your signature.");
        }
    }

    byte[] forIssue(SessionIdentity actor,boolean useSaved,MultipartFile image) {
        if (!useSaved) return clean(image);
        if (image!=null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose either the saved signature or a new one.");
        return find(actor).orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                "Your saved signature is unavailable. Save a new signature or draw one."));
    }

    static byte[] clean(MultipartFile image) {
        if (image==null || image.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Draw a signature or upload a PNG or JPEG.");
        }
        try {
            return JpegImages.signature(image);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Use a clear signature on transparent or light plain paper (PNG or JPEG, up to 2 MB), or draw it.");
        }
    }
}
