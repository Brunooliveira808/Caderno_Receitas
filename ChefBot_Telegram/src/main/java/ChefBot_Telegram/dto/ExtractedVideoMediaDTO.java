package ChefBot_Telegram.dto;

import java.util.List;

public record ExtractedVideoMediaDTO(
    VideoMetadataDTO metadata,
    byte[] audioBytes,
    String audioMimeType,
    List<byte[]> frames
) {}
