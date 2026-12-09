package com.afterframe.backend.identity;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

record MemberProfile(String displayName, boolean hasAvatar, String preferredLocale,
                     boolean directorRankingNavVisible, boolean directorRankingShareVisible,
                     boolean ratingsShareVisible) {
    static final int MAX_UPLOAD_BYTES = 2 * 1024 * 1024;
    private static final int MAX_INPUT_EDGE = 4096;
    private static final int AVATAR_EDGE = 192;

    static String normalizeLocale(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Supported locales are en, es-MX, and zh-CN.");
        }
        String trimmed = raw.strip();
        if ("en".equalsIgnoreCase(trimmed)) return "en";
        if ("es-MX".equalsIgnoreCase(trimmed) || "es".equalsIgnoreCase(trimmed)) return "es-MX";
        if ("zh-CN".equalsIgnoreCase(trimmed) || "zh".equalsIgnoreCase(trimmed) || "zh-Hans".equalsIgnoreCase(trimmed)) {
            return "zh-CN";
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Supported locales are en, es-MX, and zh-CN.");
    }

    static String normalizeName(String displayName) {
        if (displayName == null || displayName.isBlank()) return null;
        String name = displayName.strip();
        if (name.codePointCount(0, name.length()) > 40 || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use up to 40 characters for your display name.");
        }
        return name;
    }

    static byte[] encodeAvatar(byte[] uploaded) {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(uploaded))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw invalidAvatar();
            var reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!format.equalsIgnoreCase("JPEG") && !format.equalsIgnoreCase("PNG")) throw invalidAvatar();
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                int longestEdge = Math.max(width, height);
                if (width < 1 || height < 1 || longestEdge > MAX_INPUT_EDGE) throw invalidAvatar();
                var params = reader.getDefaultReadParam();
                int step = Math.max(1, longestEdge / (AVATAR_EDGE * 2));
                params.setSourceSubsampling(step, step, 0, 0);
                var source = reader.read(0, params);
                double scale = Math.min(1, (double) AVATAR_EDGE / longestEdge);
                var resized = new BufferedImage(Math.max(1, (int) Math.round(width * scale)),
                        Math.max(1, (int) Math.round(height * scale)), BufferedImage.TYPE_INT_ARGB);
                var graphics = resized.createGraphics();
                try {
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    graphics.drawImage(source, 0, 0, resized.getWidth(), resized.getHeight(), null);
                } finally {
                    graphics.dispose();
                }
                var output = new ByteArrayOutputStream();
                if (!ImageIO.write(resized, "png", output)) throw new IllegalStateException("PNG writer unavailable.");
                return output.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException invalidImage) {
            throw invalidAvatar();
        }
    }

    private static ResponseStatusException invalidAvatar() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a valid JPEG or PNG up to 4096 pixels per side.");
    }
}
