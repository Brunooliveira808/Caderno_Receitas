package ChefBot_Telegram.security;

import ChefBot_Telegram.exception.InvalidVideoUrlException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

import java.net.InetAddress;
import java.net.UnknownHostException;

import static org.junit.jupiter.api.Assertions.*;

class VideoUrlValidatorTest {

    private final VideoUrlValidator publicDnsValidator = new VideoUrlValidator(
        host -> new InetAddress[]{InetAddress.getByAddress(host, new byte[]{(byte) 142, (byte) 250, 79, 46})}
    );

    @Test
    void acceptsValidCanonicalYoutubeShortsAndWatch() {
        var shorts = publicDnsValidator.validateSyntaxAndCanonicalize(
            "https://www.youtube.com/shorts/dQw4w9WgXcQ?si=track123#frag"
        );
        assertEquals("youtube", shorts.platform());
        assertEquals("https://www.youtube.com/shorts/dQw4w9WgXcQ", shorts.canonicalUrl());

        var watch = publicDnsValidator.validateSyntaxAndCanonicalize(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123&index=2"
        );
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", watch.canonicalUrl());

        var shortLink = publicDnsValidator.validateSyntaxAndCanonicalize("https://youtu.be/dQw4w9WgXcQ?t=10");
        assertEquals("https://youtu.be/dQw4w9WgXcQ", shortLink.canonicalUrl());
    }

    @Test
    void acceptsValidInstagramAndTikTokUrls() {
        var reel = publicDnsValidator.validateSyntaxAndCanonicalize("https://www.instagram.com/reel/C8abc123_X/?igsh=foo");
        assertEquals("instagram", reel.platform());
        assertEquals("https://www.instagram.com/reel/C8abc123_X/", reel.canonicalUrl());

        var tiktok = publicDnsValidator.validateSyntaxAndCanonicalize("https://vm.tiktok.com/ZM6abc123/");
        assertEquals("tiktok", tiktok.platform());
        assertEquals("https://vm.tiktok.com/ZM6abc123", tiktok.canonicalUrl());

        var tiktokUserVideo = publicDnsValidator.validateSyntaxAndCanonicalize("https://www.tiktok.com/@chef.cat/video/7390123456789012345?is_from_webapp=1");
        assertEquals("https://www.tiktok.com/@chef.cat/video/7390123456789012345", tiktokUserVideo.canonicalUrl());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "",
        "   ",
        "http://www.youtube.com/watch?v=dQw4w9WgXcQ",
        "file:///etc/passwd",
        "gopher://127.0.0.1:6379/_INFO",
        "//www.youtube.com/shorts/dQw4w9WgXcQ",
        "https://www.youtube.com@169.254.169.254/latest/meta-data/",
        "https://www.youtube.com%40127.0.0.1/watch?v=dQw4w9WgXcQ",
        "https://evil.com\\@www.youtube.com/watch?v=dQw4w9WgXcQ",
        "https://www.youtube.com:8080/watch?v=dQw4w9WgXcQ",
        "https://www.youtube.com:/watch?v=dQw4w9WgXcQ",
        "https://www.youtube.com/shorts/dQw4w9WgXcQ\n"
    })
    void rejectsMalformedOrUnsafeSyntaxWith400(String input) {
        InvalidVideoUrlException ex = assertThrows(
            InvalidVideoUrlException.class,
            () -> publicDnsValidator.validateSyntaxAndCanonicalize(input)
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        assertEquals("VIDEO_URL_INVALID_SYNTAX", ex.getCode());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "https://notyoutube.com/watch?v=dQw4w9WgXcQ",
        "https://youtube.com.evil.com/watch?v=dQw4w9WgXcQ",
        "https://127.0.0.1/watch?v=dQw4w9WgXcQ",
        "https://2130706433/watch?v=dQw4w9WgXcQ",
        "https://0177.0.0.1/watch?v=dQw4w9WgXcQ",
        "https://[::ffff:127.0.0.1]/watch?v=dQw4w9WgXcQ",
        "https://www.youtube.com/playlist?list=PL12345",
        "https://www.youtube.com/@cheffulano",
        "https://www.instagram.com/explore/",
        "https://www.youtube.com/watch?v=abc$(id)"
    })
    void rejectsDisallowedDomainsAndNonVideoPathsWith422(String input) {
        InvalidVideoUrlException ex = assertThrows(
            InvalidVideoUrlException.class,
            () -> publicDnsValidator.validateSyntaxAndCanonicalize(input)
        );
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, ex.getStatus());
        assertEquals("VIDEO_URL_DOMAIN_NOT_ALLOWED", ex.getCode());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "127.0.0.1",
        "10.0.0.5",
        "172.17.0.2",
        "192.168.1.10",
        "169.254.169.254",
        "100.64.0.1",
        "::1",
        "fc00::1",
        "fd00:ec2::254",
        "fe80::1",
        "::ffff:192.168.1.1",
        "64:ff9b::10.0.0.1"
    })
    void rejectsPrivateAndInternalResolvedIps(String ipLiteral) {
        VideoUrlValidator validator = new VideoUrlValidator(
            host -> new InetAddress[]{InetAddress.getByName(ipLiteral)}
        );
        var validated = validator.validateSyntaxAndCanonicalize("https://www.youtube.com/shorts/dQw4w9WgXcQ");

        InvalidVideoUrlException ex = assertThrows(
            InvalidVideoUrlException.class,
            () -> validator.verifyPublicDns(validated)
        );
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, ex.getStatus());
        assertEquals("VIDEO_URL_FORBIDDEN_IP", ex.getCode());
    }

    @Test
    void rejectsDnsResolutionFailure() {
        VideoUrlValidator failingDns = new VideoUrlValidator(host -> {
            throw new UnknownHostException(host);
        });
        var validated = failingDns.validateSyntaxAndCanonicalize("https://www.youtube.com/shorts/dQw4w9WgXcQ");

        InvalidVideoUrlException ex = assertThrows(
            InvalidVideoUrlException.class,
            () -> failingDns.verifyPublicDns(validated)
        );
        assertEquals("VIDEO_URL_DNS_FAILED", ex.getCode());
    }
}
