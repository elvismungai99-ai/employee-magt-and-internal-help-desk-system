package com.leavemgt.common.security;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/**
 * Validates uploaded binary content against declared file extensions (magic-byte inspection)
 * and derives strict server-side MIME types rather than trusting client-supplied headers.
 */
public final class FileUploadSecurityValidator {

    private static final Map<String, String> SAFE_MIME_TYPES = Map.ofEntries(
            Map.entry("pdf", "application/pdf"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("webp", "image/webp"),
            Map.entry("txt", "text/plain; charset=UTF-8"),
            Map.entry("csv", "text/csv; charset=UTF-8"),
            Map.entry("doc", "application/msword"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("zip", "application/zip")
    );

    private FileUploadSecurityValidator() {}

    public static String resolveSafeMimeType(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "application/octet-stream";
        }
        int dotIdx = fileName.lastIndexOf('.');
        if (dotIdx < 0 || dotIdx == fileName.length() - 1) {
            return "application/octet-stream";
        }
        String ext = fileName.substring(dotIdx + 1).toLowerCase(Locale.ROOT);
        return SAFE_MIME_TYPES.getOrDefault(ext, "application/octet-stream");
    }

    public static void validateMagicBytes(MultipartFile file, String extension) throws IOException {
        if (file == null || extension == null) {
            throw new IllegalArgumentException("Invalid file or extension");
        }
        String ext = extension.toLowerCase(Locale.ROOT);
        byte[] header = readLeadingBytes(file, 512);
        if (header.length == 0) {
            throw new IllegalArgumentException("Uploaded file has no readable content");
        }

        boolean valid = switch (ext) {
            case "pdf" -> startsWith(header, new byte[]{0x25, 0x50, 0x44, 0x46, 0x2D}); // %PDF-
            case "png" -> startsWith(header, new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
            case "jpg", "jpeg" -> startsWith(header, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});
            case "gif" -> startsWith(header, "GIF87a".getBytes(StandardCharsets.US_ASCII))
                    || startsWith(header, "GIF89a".getBytes(StandardCharsets.US_ASCII));
            case "webp" -> header.length >= 12
                    && startsWith(header, "RIFF".getBytes(StandardCharsets.US_ASCII))
                    && matchesAt(header, 8, "WEBP".getBytes(StandardCharsets.US_ASCII));
            case "zip", "docx", "xlsx" -> startsWith(header, new byte[]{0x50, 0x4B, 0x03, 0x04})
                    || startsWith(header, new byte[]{0x50, 0x4B, 0x05, 0x06})
                    || startsWith(header, new byte[]{0x50, 0x4B, 0x07, 0x08});
            case "doc", "xls" -> startsWith(header, new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1});
            case "txt", "csv" -> isSafePlainText(header);
            default -> false;
        };

        if (!valid) {
            throw new IllegalArgumentException(
                    "Uploaded file content does not match declared ." + ext + " format or contains disallowed active content."
            );
        }
    }

    private static byte[] readLeadingBytes(MultipartFile file, int maxBytes) throws IOException {
        try (InputStream is = file.getInputStream()) {
            return is.readNBytes(maxBytes);
        }
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        return matchesAt(data, 0, prefix);
    }

    private static boolean matchesAt(byte[] data, int offset, byte[] expected) {
        if (data.length < offset + expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if (data[offset + i] != expected[i]) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSafePlainText(byte[] sample) {
        for (byte b : sample) {
            if (b == 0x00) {
                return false; // Binary payload masquerading as text
            }
        }
        String text = new String(sample, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        return !text.contains("<script")
                && !text.contains("<html")
                && !text.contains("<!doctype")
                && !text.contains("<svg")
                && !text.contains("<iframe")
                && !text.contains("javascript:");
    }
}
