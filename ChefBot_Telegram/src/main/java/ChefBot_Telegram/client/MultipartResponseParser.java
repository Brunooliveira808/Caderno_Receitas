package ChefBot_Telegram.client;

import ChefBot_Telegram.dto.ExtractedVideoMediaDTO;
import ChefBot_Telegram.dto.VideoMetadataDTO;
import ChefBot_Telegram.exception.VideoExtractionException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Parser binário enxuto e limitado para respostas multipart/form-data vindas do video-extractor,
 * protegendo a JVM (-Xmx512m) contra respostas gigantes ou malformadas.
 */
final class MultipartResponseParser {

    static final int MAX_TOTAL_BYTES = 5 * 1024 * 1024;
    static final int MAX_METADATA_BYTES = 128 * 1024;
    static final int MAX_AUDIO_BYTES = 2 * 1024 * 1024;
    static final int MAX_FRAME_BYTES = 512 * 1024;
    static final int MAX_FRAMES = 6;

    private static final byte[] HEADER_SEPARATOR = "\r\n\r\n".getBytes(StandardCharsets.US_ASCII);

    private MultipartResponseParser() {}

    static ExtractedVideoMediaDTO parse(InputStream inputStream, String boundary, ObjectMapper objectMapper)
            throws IOException {
        if (boundary == null || boundary.isBlank()) {
            throw new VideoExtractionException(
                HttpStatus.BAD_GATEWAY,
                "INVALID_EXTRACTOR_RESPONSE",
                "Resposta inválida do extrator de vídeo (boundary ausente)."
            );
        }

        byte[] payload = readBounded(inputStream, MAX_TOTAL_BYTES);
        byte[] delimiter = ("--" + boundary).getBytes(StandardCharsets.US_ASCII);

        VideoMetadataDTO metadata = null;
        byte[] audioBytes = null;
        String audioMimeType = null;
        List<byte[]> frames = new ArrayList<>();

        int pos = indexOf(payload, delimiter, 0);
        while (pos >= 0) {
            int afterDelimiter = pos + delimiter.length;
            if (afterDelimiter + 1 < payload.length && payload[afterDelimiter] == '-' && payload[afterDelimiter + 1] == '-') {
                break; // end boundary --boundary--
            }
            int partStart = skipCrlf(payload, afterDelimiter);
            int nextDelimiter = indexOf(payload, delimiter, partStart);
            if (nextDelimiter < 0) {
                break;
            }

            int partEnd = trimTrailingCrlf(payload, partStart, nextDelimiter);
            int headerEnd = indexOf(payload, HEADER_SEPARATOR, partStart);
            if (headerEnd >= 0 && headerEnd < partEnd) {
                String headersText = new String(payload, partStart, headerEnd - partStart, StandardCharsets.UTF_8);
                int bodyStart = headerEnd + HEADER_SEPARATOR.length;
                byte[] partBody = Arrays.copyOfRange(payload, bodyStart, partEnd);

                String partName = extractPartName(headersText);
                String partContentType = extractHeaderValue(headersText, "content-type");

                if ("metadata".equals(partName)) {
                    if (partBody.length > MAX_METADATA_BYTES) {
                        throw tooLargePart("Metadados excederam o limite.");
                    }
                    metadata = objectMapper.readValue(partBody, VideoMetadataDTO.class);
                } else if ("audio".equals(partName)) {
                    if (partBody.length > MAX_AUDIO_BYTES) {
                        throw tooLargePart("Áudio extraído excedeu o limite permitido.");
                    }
                    audioBytes = partBody;
                    audioMimeType = partContentType;
                } else if ("frames".equals(partName) && frames.size() < MAX_FRAMES) {
                    if (partBody.length > MAX_FRAME_BYTES) {
                        throw tooLargePart("Frame extraído excedeu o limite permitido.");
                    }
                    if (partBody.length > 0) {
                        frames.add(partBody);
                    }
                }
            }
            pos = nextDelimiter;
        }

        if (metadata == null) {
            throw new VideoExtractionException(
                HttpStatus.BAD_GATEWAY,
                "INVALID_EXTRACTOR_RESPONSE",
                "Resposta do extrator de vídeo sem metadados válidos."
            );
        }

        if (audioMimeType == null || audioMimeType.isBlank()) {
            audioMimeType = metadata.audioMimeType();
        }
        return new ExtractedVideoMediaDTO(metadata, audioBytes, audioMimeType, List.copyOf(frames));
    }

    private static byte[] readBounded(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new VideoExtractionException(
                    HttpStatus.BAD_GATEWAY,
                    "EXTRACTOR_RESPONSE_TOO_LARGE",
                    "A mídia retornada pelo extrator excedeu o limite máximo permitido."
                );
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static VideoExtractionException tooLargePart(String msg) {
        return new VideoExtractionException(HttpStatus.BAD_GATEWAY, "EXTRACTOR_RESPONSE_TOO_LARGE", msg);
    }

    private static int skipCrlf(byte[] data, int idx) {
        if (idx + 1 < data.length && data[idx] == '\r' && data[idx + 1] == '\n') {
            return idx + 2;
        }
        if (idx < data.length && data[idx] == '\n') {
            return idx + 1;
        }
        return idx;
    }

    private static int trimTrailingCrlf(byte[] data, int start, int endExclusive) {
        if (endExclusive - 2 >= start && data[endExclusive - 2] == '\r' && data[endExclusive - 1] == '\n') {
            return endExclusive - 2;
        }
        if (endExclusive - 1 >= start && data[endExclusive - 1] == '\n') {
            return endExclusive - 1;
        }
        return endExclusive;
    }

    private static int indexOf(byte[] haystack, byte[] needle, int fromIndex) {
        if (needle.length == 0) return fromIndex;
        int limit = haystack.length - needle.length;
        for (int i = Math.max(0, fromIndex); i <= limit; i++) {
            boolean match = true;
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    match = false;
                    break;
                }
            }
            if (match) return i;
        }
        return -1;
    }

    private static String extractPartName(String headersText) {
        String disposition = extractHeaderValue(headersText, "content-disposition");
        if (disposition == null) return null;
        int idx = disposition.indexOf("name=\"");
        if (idx < 0) return null;
        int start = idx + 6;
        int end = disposition.indexOf('"', start);
        return end > start ? disposition.substring(start, end) : null;
    }

    private static String extractHeaderValue(String headersText, String targetHeaderLower) {
        for (String line : headersText.split("\\r?\\n")) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim().toLowerCase(Locale.ROOT).equals(targetHeaderLower)) {
                return line.substring(colon + 1).trim();
            }
        }
        return null;
    }
}
