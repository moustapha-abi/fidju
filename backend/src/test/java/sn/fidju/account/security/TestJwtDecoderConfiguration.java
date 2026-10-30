package sn.fidju.account.security;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Remplace la lecture des clés du royaume par la clé publique de {@link TestTokens}, en gardant les mêmes contrôles
 * que le cœur (bean {@code fidjuJwtValidator}).
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestJwtDecoderConfiguration {

    @Bean
    @Primary
    JwtDecoder testJwtDecoder(OAuth2TokenValidator<Jwt> fidjuJwtValidator) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(TestTokens.publicKey()).build();
        decoder.setJwtValidator(fidjuJwtValidator);
        return decoder;
    }
}
