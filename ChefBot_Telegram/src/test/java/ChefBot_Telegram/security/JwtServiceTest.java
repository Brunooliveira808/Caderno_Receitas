package ChefBot_Telegram.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {

    @Test
    @DisplayName("Deve falhar no startup em prod quando JWT_SECRET estiver vazio")
    void shouldFailInProdWhenSecretIsBlank() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");

        IllegalStateException ex = assertThrows(IllegalStateException.class,
            () -> new JwtService("", 30, env));
        assertTrue(ex.getMessage().contains("obrigatório"));
    }

    @Test
    @DisplayName("Deve falhar no startup em prod quando JWT_SECRET usar o segredo padrão legado")
    void shouldFailInProdWhenSecretUsesLegacyDefault() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");

        IllegalStateException ex = assertThrows(IllegalStateException.class,
            () -> new JwtService(JwtService.LEGACY_INSECURE_SECRET, 30, env));
        assertTrue(ex.getMessage().contains("legado"));
    }

    @Test
    @DisplayName("Deve falhar no startup em prod quando JWT_SECRET tiver menos de 32 bytes")
    void shouldFailInProdWhenSecretIsTooShort() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");

        IllegalStateException ex = assertThrows(IllegalStateException.class,
            () -> new JwtService("chave-curta-123", 30, env));
        assertTrue(ex.getMessage().contains("32 bytes"));
    }

    @Test
    @DisplayName("Deve aceitar JWT_SECRET forte em prod")
    void shouldSucceedInProdWithStrongSecret() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");

        assertDoesNotThrow(() -> new JwtService("uma_chave_secreta_forte_e_aleatoria_para_producao_2026!", 30, env));
    }

    @Test
    @DisplayName("Deve permitir fallback padrão em dev")
    void shouldAllowFallbackInDev() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev");

        assertDoesNotThrow(() -> new JwtService("", 30, env));
    }
}
