package ChefBot_Telegram.security;

import ChefBot_Telegram.exception.InvalidVideoUrlException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.net.IDN;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class VideoUrlValidator {

    private static final int MAX_URL_LENGTH = 2048;

    private static final Set<String> YOUTUBE_HOSTS = Set.of(
        "youtube.com",
        "www.youtube.com",
        "m.youtube.com",
        "music.youtube.com",
        "youtu.be"
    );

    private static final Set<String> INSTAGRAM_HOSTS = Set.of(
        "instagram.com",
        "www.instagram.com"
    );

    private static final Set<String> TIKTOK_HOSTS = Set.of(
        "tiktok.com",
        "www.tiktok.com",
        "m.tiktok.com",
        "vm.tiktok.com",
        "vt.tiktok.com"
    );

    private static final Pattern YOUTUBE_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Pattern YOUTUBE_SHORTS_PATH = Pattern.compile("^/shorts/[A-Za-z0-9_-]{11}/?$");
    private static final Pattern YOUTUBE_SHORTLINK_PATH = Pattern.compile("^/[A-Za-z0-9_-]{11}/?$");
    private static final Pattern INSTAGRAM_VIDEO_PATH = Pattern.compile("^/(?:reel|reels|p|share/reel|share/p)/[A-Za-z0-9_-]+/?$");
    private static final Pattern TIKTOK_LONG_PATH = Pattern.compile("^/@[A-Za-z0-9_.]+/video/\\d+/?$");
    private static final Pattern TIKTOK_SHORT_PATH = Pattern.compile("^/t/[A-Za-z0-9]+/?$");
    private static final Pattern TIKTOK_SUB_SHORT_PATH = Pattern.compile("^/[A-Za-z0-9]+/?$");

    private static final Pattern IPV4_LITERAL = Pattern.compile("^\\d{1,3}(?:\\.\\d{1,3}){3}$");
    private static final Pattern NUMERIC_OR_HEX_IP = Pattern.compile("^(?:\\d+|0x[0-9a-fA-F]+|0[0-7]+(?:\\.0?[0-7]+){0,3})$");

    @FunctionalInterface
    public interface DnsResolver {
        InetAddress[] resolveAll(String host) throws UnknownHostException;
    }

    public record ValidatedVideoUrl(String canonicalUrl, String host, String platform) {}

    private final DnsResolver dnsResolver;

    @Autowired
    public VideoUrlValidator() {
        this(InetAddress::getAllByName);
    }

    VideoUrlValidator(DnsResolver dnsResolver) {
        this.dnsResolver = dnsResolver;
    }

    /**
     * Valida sintaxe, esquema, ausência de userinfo, porta, IDNA, allowlist exata de domínios
     * e padrão de path de vídeo único, retornando a URL normalizada.
     */
    public ValidatedVideoUrl validateSyntaxAndCanonicalize(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank() || rawUrl.length() > MAX_URL_LENGTH) {
            throw invalidSyntax("URL inválida. Informe um link HTTPS válido do YouTube, Instagram ou TikTok.");
        }

        if (containsUnsafeChars(rawUrl)) {
            throw invalidSyntax("URL contém caracteres ou espaços inválidos.");
        }

        if (!rawUrl.regionMatches(true, 0, "https://", 0, 8)) {
            throw invalidSyntax("Apenas links HTTPS são permitidos.");
        }

        String afterScheme = rawUrl.substring(8);
        if (afterScheme.startsWith("/") || afterScheme.contains("://")) {
            throw invalidSyntax("Formato de URL inválido.");
        }

        String rawAuthority = extractRawAuthority(afterScheme);
        if (rawAuthority.isEmpty() || rawAuthority.contains("@") || rawAuthority.toLowerCase(Locale.ROOT).contains("%40")) {
            throw invalidSyntax("Credenciais na URL não são permitidas.");
        }
        if (hasForbiddenPortInAuthority(rawAuthority)) {
            throw invalidSyntax("Porta explícita não permitida na URL.");
        }

        URI uri;
        try {
            uri = new URI(rawUrl);
        } catch (URISyntaxException e) {
            throw invalidSyntax("URL malformada.");
        }

        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null) {
            throw invalidSyntax("URL inválida.");
        }

        int port = uri.getPort();
        if (port != -1 && port != 443) {
            throw invalidSyntax("Porta explícita não permitida na URL.");
        }

        String rawHost = uri.getHost();
        if (rawHost == null || rawHost.isBlank() || rawHost.startsWith(".") || rawHost.endsWith(".") || rawHost.contains("%")) {
            throw unsupportedDomain("Domínio da URL inválido ou não permitido.");
        }

        if (looksLikeIpLiteral(rawHost)) {
            throw unsupportedDomain("Endereços IP diretos não são permitidos.");
        }

        String asciiHost;
        try {
            asciiHost = IDN.toASCII(rawHost, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            throw unsupportedDomain("Domínio internacionalizado inválido.");
        }

        String platform = resolvePlatform(asciiHost);
        if (platform == null) {
            throw unsupportedDomain("Plataforma não suportada. Use links do YouTube Shorts, Instagram Reels ou TikTok.");
        }

        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) {
            throw unsupportedDomain("Informe o link direto de um vídeo.");
        }

        String canonicalUrl = validateAndCanonicalizePath(platform, asciiHost, path, uri.getRawQuery());
        return new ValidatedVideoUrl(canonicalUrl, asciiHost, platform);
    }

    /**
     * Resolve DNS e falha fechado caso qualquer endereço A/AAAA pertença a rede privada, loopback,
     * link-local/IMDS, CGNAT, ULA, NAT64 ou multicast.
     */
    public void verifyPublicDns(ValidatedVideoUrl validated) {
        if (validated == null || validated.host() == null || validated.host().isBlank()) {
            throw unsupportedDomain("Domínio inválido.");
        }
        InetAddress[] addresses;
        try {
            addresses = dnsResolver.resolveAll(validated.host());
        } catch (UnknownHostException e) {
            throw new InvalidVideoUrlException(
                "VIDEO_URL_DNS_FAILED",
                "Não foi possível validar o endereço do vídeo informado.",
                HttpStatus.UNPROCESSABLE_ENTITY
            );
        }

        if (addresses == null || addresses.length == 0) {
            throw new InvalidVideoUrlException(
                "VIDEO_URL_DNS_FAILED",
                "Não foi possível validar o endereço do vídeo informado.",
                HttpStatus.UNPROCESSABLE_ENTITY
            );
        }

        for (InetAddress address : addresses) {
            if (isForbiddenAddress(address)) {
                throw new InvalidVideoUrlException(
                    "VIDEO_URL_FORBIDDEN_IP",
                    "Não foi possível validar o endereço do vídeo informado.",
                    HttpStatus.UNPROCESSABLE_ENTITY
                );
            }
        }
    }

    private String validateAndCanonicalizePath(String platform, String host, String path, String rawQuery) {
        return switch (platform) {
            case "youtube" -> {
                if ("youtu.be".equals(host)) {
                    if (!YOUTUBE_SHORTLINK_PATH.matcher(path).matches()) {
                        throw unsupportedDomain("Link curto do YouTube inválido. Envie um vídeo individual.");
                    }
                    String id = path.replaceAll("/+$", "");
                    yield "https://youtu.be" + id;
                }
                if ("/watch".equals(path)) {
                    String videoId = extractQueryParam(rawQuery, "v");
                    if (videoId == null || !YOUTUBE_ID_PATTERN.matcher(videoId).matches()) {
                        throw unsupportedDomain("Link do YouTube deve apontar para um vídeo específico.");
                    }
                    yield "https://" + host + "/watch?v=" + videoId;
                }
                if (YOUTUBE_SHORTS_PATH.matcher(path).matches()) {
                    yield "https://" + host + path.replaceAll("/+$", "");
                }
                throw unsupportedDomain("Envie o link de um vídeo individual ou Shorts do YouTube (playlists e canais não são suportados).");
            }
            case "instagram" -> {
                if (!INSTAGRAM_VIDEO_PATH.matcher(path).matches()) {
                    throw unsupportedDomain("Envie o link direto de um Reel ou post de vídeo do Instagram.");
                }
                String cleanPath = path.replaceAll("/+$", "") + "/";
                yield "https://" + host + cleanPath;
            }
            case "tiktok" -> {
                boolean valid = ("vm.tiktok.com".equals(host) || "vt.tiktok.com".equals(host))
                    ? TIKTOK_SUB_SHORT_PATH.matcher(path).matches()
                    : (TIKTOK_LONG_PATH.matcher(path).matches() || TIKTOK_SHORT_PATH.matcher(path).matches());
                if (!valid) {
                    throw unsupportedDomain("Envie o link direto de um vídeo do TikTok.");
                }
                String cleanPath = path.replaceAll("/+$", "");
                yield "https://" + host + cleanPath;
            }
            default -> throw unsupportedDomain("Plataforma não suportada.");
        };
    }

    static boolean isForbiddenAddress(InetAddress address) {
        if (address == null) {
            return true;
        }
        if (address.isAnyLocalAddress()
            || address.isLoopbackAddress()
            || address.isLinkLocalAddress()
            || address.isSiteLocalAddress()
            || address.isMulticastAddress()) {
            return true;
        }

        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address && bytes.length == 4) {
            return isForbiddenIpv4Bytes(bytes);
        }

        if (address instanceof Inet6Address && bytes.length == 16) {
            // ::ffff:0:0/96 (IPv4-mapped IPv6) ou ::/96 (IPv4-compatible)
            if (isAllZero(bytes, 0, 10)
                && ((bytes[10] == (byte) 0xff && bytes[11] == (byte) 0xff) || (bytes[10] == 0 && bytes[11] == 0))) {
                byte[] v4 = {bytes[12], bytes[13], bytes[14], bytes[15]};
                return isForbiddenIpv4Bytes(v4);
            }
            // NAT64: 64:ff9b::/96 e 64:ff9b:1::/48
            if (bytes[0] == 0x00 && bytes[1] == 0x64 && bytes[2] == (byte) 0xff && bytes[3] == (byte) 0x9b) {
                return true;
            }
            // 100::/64 (Discard-Only)
            if (bytes[0] == 0x01 && bytes[1] == 0x00 && isAllZero(bytes, 2, 8)) {
                return true;
            }
            // Teredo 2001::/32, Benchmarking 2001:2::/48, Documentation 2001:db8::/32
            if (bytes[0] == 0x20 && bytes[1] == 0x01) {
                if ((bytes[2] == 0x00 && bytes[3] == 0x00)
                    || (bytes[2] == 0x00 && bytes[3] == 0x02 && bytes[4] == 0x00 && bytes[5] == 0x00)
                    || (bytes[2] == 0x0d && bytes[3] == (byte) 0xb8)) {
                    return true;
                }
            }
            // 6to4: 2002::/16 (extrai IPv4 em bytes 2..5)
            if (bytes[0] == 0x20 && bytes[1] == 0x02) {
                byte[] v4 = {bytes[2], bytes[3], bytes[4], bytes[5]};
                if (isForbiddenIpv4Bytes(v4)) {
                    return true;
                }
            }
            // fc00::/7 (Unique Local Address, inclui fd00::/8 como fd00:ec2::254)
            if ((bytes[0] & 0xfe) == 0xfc) {
                return true;
            }
            // fe80::/10 (Link-local)
            if (bytes[0] == (byte) 0xfe && (bytes[1] & 0xc0) == 0x80) {
                return true;
            }
            // ff00::/8 (Multicast)
            if ((bytes[0] & 0xff) == 0xff) {
                return true;
            }
        }
        return false;
    }

    private static boolean isForbiddenIpv4Bytes(byte[] bytes) {
        int b0 = bytes[0] & 0xff;
        int b1 = bytes[1] & 0xff;
        int b2 = bytes[2] & 0xff;

        if (b0 == 0) return true;                          // 0.0.0.0/8
        if (b0 == 10) return true;                         // 10.0.0.0/8
        if (b0 == 100 && b1 >= 64 && b1 <= 127) return true; // 100.64.0.0/10 (CGNAT)
        if (b0 == 127) return true;                        // 127.0.0.0/8
        if (b0 == 169 && b1 == 254) return true;           // 169.254.0.0/16 (IMDS / link-local)
        if (b0 == 172 && b1 >= 16 && b1 <= 31) return true;  // 172.16.0.0/12 (inclui Docker bridge)
        if (b0 == 192 && b1 == 0 && b2 == 0) return true;    // 192.0.0.0/24
        if (b0 == 192 && b1 == 0 && b2 == 2) return true;    // 192.0.2.0/24 (TEST-NET-1)
        if (b0 == 192 && b1 == 168) return true;             // 192.168.0.0/16
        if (b0 == 198 && (b1 == 18 || b1 == 19)) return true; // 198.18.0.0/15 (Benchmarking)
        if (b0 == 198 && b1 == 51 && b2 == 100) return true; // 198.51.100.0/24 (TEST-NET-2)
        if (b0 == 203 && b1 == 0 && b2 == 113) return true;  // 203.0.113.0/24 (TEST-NET-3)
        if (b0 >= 224) return true;                          // 224.0.0.0/4 multicast + 240.0.0.0/4 reserved
        return false;
    }

    private static boolean isAllZero(byte[] bytes, int start, int endExclusive) {
        for (int i = start; i < endExclusive; i++) {
            if (bytes[i] != 0) return false;
        }
        return true;
    }

    private static boolean containsUnsafeChars(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c <= 0x20 || c == 0x7F || c == '\\' || Character.isWhitespace(c)) {
                return true;
            }
        }
        return false;
    }

    private static String extractRawAuthority(String afterScheme) {
        int end = afterScheme.length();
        for (int i = 0; i < afterScheme.length(); i++) {
            char c = afterScheme.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        return afterScheme.substring(0, end);
    }

    private static boolean hasForbiddenPortInAuthority(String rawAuthority) {
        if (rawAuthority.startsWith("[")) {
            int closeBracket = rawAuthority.indexOf(']');
            if (closeBracket < 0) return true;
            String afterBracket = rawAuthority.substring(closeBracket + 1);
            if (afterBracket.isEmpty()) return false;
            return !":443".equals(afterBracket);
        }
        int colonIdx = rawAuthority.indexOf(':');
        if (colonIdx < 0) return false;
        return !":443".equals(rawAuthority.substring(colonIdx));
    }

    private static boolean looksLikeIpLiteral(String host) {
        String clean = host.startsWith("[") && host.endsWith("]")
            ? host.substring(1, host.length() - 1)
            : host;
        return clean.contains(":")
            || IPV4_LITERAL.matcher(clean).matches()
            || NUMERIC_OR_HEX_IP.matcher(clean).matches();
    }

    private static String resolvePlatform(String asciiHost) {
        if (YOUTUBE_HOSTS.contains(asciiHost)) return "youtube";
        if (INSTAGRAM_HOSTS.contains(asciiHost)) return "instagram";
        if (TIKTOK_HOSTS.contains(asciiHost)) return "tiktok";
        return null;
    }

    private static String extractQueryParam(String rawQuery, String key) {
        if (rawQuery == null || rawQuery.isEmpty()) return null;
        for (String pair : rawQuery.split("&")) {
            int idx = pair.indexOf('=');
            String k = idx >= 0 ? pair.substring(0, idx) : pair;
            if (key.equals(k)) {
                String v = idx >= 0 ? pair.substring(idx + 1) : "";
                return URLDecoder.decode(v, StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static InvalidVideoUrlException invalidSyntax(String msg) {
        return new InvalidVideoUrlException("VIDEO_URL_INVALID_SYNTAX", msg, HttpStatus.BAD_REQUEST);
    }

    private static InvalidVideoUrlException unsupportedDomain(String msg) {
        return new InvalidVideoUrlException("VIDEO_URL_DOMAIN_NOT_ALLOWED", msg, HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
