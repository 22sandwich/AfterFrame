package com.afterframe.backend.identity;

import java.io.IOException;
import java.sql.Types;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/me/profile")
@Profile("local-db & !wikidata-import")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class MemberProfileController {
    private final JdbcClient jdbc;
    private final MemberProfiles profiles;

    MemberProfileController(JdbcClient jdbc, MemberProfiles profiles) {
        this.jdbc = jdbc;
        this.profiles = profiles;
    }

    @GetMapping
    MemberProfile read(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member) {
        return profiles.read(member.id());
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setName(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member, @RequestBody ProfileInput input) {
        jdbc.sql("UPDATE users SET display_name = :name WHERE id = :id")
                .param("name", MemberProfile.normalizeName(input.displayName()), Types.VARCHAR)
                .param("id", member.id()).update();
    }

    @GetMapping("/avatar")
    ResponseEntity<byte[]> avatar(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member) {
        byte[] avatar = jdbc.sql("SELECT avatar_png FROM users WHERE id = :id AND avatar_png IS NOT NULL")
                .param("id", member.id()).query((row, index) -> row.getBytes("avatar_png"))
                .optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
                .header("Cross-Origin-Resource-Policy", "same-origin").contentType(MediaType.IMAGE_PNG).body(avatar);
    }

    @PutMapping(path = "/avatar", consumes = {MediaType.IMAGE_JPEG_VALUE, MediaType.IMAGE_PNG_VALUE})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setAvatar(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member, HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > MemberProfile.MAX_UPLOAD_BYTES) throw tooLarge();
        byte[] uploaded = request.getInputStream().readNBytes(MemberProfile.MAX_UPLOAD_BYTES + 1);
        if (uploaded.length > MemberProfile.MAX_UPLOAD_BYTES) throw tooLarge();
        jdbc.sql("UPDATE users SET avatar_png = :avatar WHERE id = :id")
                .param("avatar", MemberProfile.encodeAvatar(uploaded), Types.BINARY)
                .param("id", member.id()).update();
    }

    @DeleteMapping("/avatar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeAvatar(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member) {
        jdbc.sql("UPDATE users SET avatar_png = NULL WHERE id = :id").param("id", member.id()).update();
    }

    @PutMapping("/locale")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setLocale(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member, @RequestBody LocaleInput input) {
        String locale = MemberProfile.normalizeLocale(input == null ? null : input.locale());
        jdbc.sql("UPDATE users SET preferred_locale = :locale WHERE id = :id")
                .param("locale", locale)
                .param("id", member.id()).update();
    }

    private static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Choose an image no larger than 2 MB.");
    }

    record ProfileInput(String displayName) {}
    record LocaleInput(String locale) {}
}
