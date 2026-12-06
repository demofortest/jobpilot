package dev.jobpilot;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

@RestController
class ResumeUpload {
    static final int MAX_EVIDENCE_LENGTH = 12000;

    @PostMapping("/api/resume/extract")
    ResponseEntity<Map<String, Object>> extract(@RequestParam("file") MultipartFile file,
                                               @RequestParam(defaultValue = "false") boolean profile) {
        String filename = file.getOriginalFilename();
        String extension = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (!extension.endsWith(".pdf") && !extension.endsWith(".txt")) {
            return error("Choose a PDF or UTF-8 text file.");
        }

        String text;
        try {
            byte[] data = file.getBytes();
            text = extension.endsWith(".pdf") ? readPdf(data)
                : StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
        } catch (IOException exception) {
            return error("This file could not be read. Try an unlocked PDF or a UTF-8 text file.");
        } catch (IllegalArgumentException exception) {
            return error(exception.getMessage());
        }

        text = text.replace("\uFEFF", "").replace("\r\n", "\n").strip();
        if (text.isBlank()) return error("No selectable text was found. Paste your résumé text or choose a text-based PDF.");
        if (text.chars().anyMatch(character -> Character.isISOControl(character)
            && character != '\n' && character != '\r' && character != '\t')) {
            return error("This file contains unsupported control characters. Try exporting it as a PDF.");
        }
        boolean truncated = text.length() > MAX_EVIDENCE_LENGTH;
        if (truncated) {
            int end = MAX_EVIDENCE_LENGTH;
            if (Character.isHighSurrogate(text.charAt(end - 1))) end--;
            text = text.substring(0, end);
        }
        if (profile) {
            ResumeProfile extracted = ResumeProfile.from(text);
            Map<String, Object> data = new java.util.LinkedHashMap<>();
            data.put("skills", extracted.skills());
            data.put("years", extracted.years());
            data.put("roles", extracted.roles());
            data.put("industries", extracted.industries());
            data.put("education", extracted.education());
            data.put("certifications", extracted.certifications());
            data.put("truncated", truncated);
            return ResponseEntity.ok(data);
        }
        return ResponseEntity.ok(Map.of("text", text, "truncated", truncated));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, Object>> tooLarge() {
        return ResponseEntity.status(413).body(Map.of("message", "Choose a file up to 2 MB."));
    }

    private String readPdf(byte[] data) throws IOException {
        try (PDDocument document = Loader.loadPDF(data)) {
            if (document.getNumberOfPages() > 10) {
                throw new IllegalArgumentException("Choose a résumé with no more than 10 pages.");
            }
            if (!document.getCurrentAccessPermission().canExtractContent()) {
                throw new IllegalArgumentException("This PDF restricts text extraction. Choose an unlocked copy.");
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            return stripper.getText(document);
        }
    }

    private ResponseEntity<Map<String, Object>> error(String message) {
        return ResponseEntity.badRequest().body(Map.of("message", message));
    }
}
