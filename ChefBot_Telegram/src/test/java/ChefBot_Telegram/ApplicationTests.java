package ChefBot_Telegram;

import ChefBot_Telegram.service.GeminiService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class ApplicationTests {

	@Autowired
	private GeminiService geminiService;

	@Value("${gemini.api.key}")
	private String configuredGeminiKey;

	@Test
	void contextLoads() {
		assertNotNull(geminiService);
		assertNotNull(configuredGeminiKey);
		assertFalse(configuredGeminiKey.isBlank());
		assertEquals(configuredGeminiKey, ReflectionTestUtils.getField(geminiService, "apiKey"));
	}

}
