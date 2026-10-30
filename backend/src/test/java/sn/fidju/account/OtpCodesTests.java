package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Génération, empreinte et comparaison du code ; sans base. */
class OtpCodesTests {

    private final OtpCodes codes = new OtpCodes(new SecureRandom());

    @Test
    void generatesOnlyDigitsOfTheRequestedLength() {
        for (int length = 4; length <= 8; length++) {
            for (int i = 0; i < 200; i++) {
                assertThat(codes.newCode(length)).matches("[0-9]{" + length + "}");
            }
        }
    }

    @Test
    void codesVaryAndUseEveryDigitIncludingLeadingZeros() {
        Set<String> generated = new HashSet<>();
        Set<Character> firstDigits = new HashSet<>();
        for (int i = 0; i < 2000; i++) {
            String code = codes.newCode(6);
            generated.add(code);
            firstDigits.add(code.charAt(0));
        }
        assertThat(generated).hasSizeGreaterThan(1900);
        assertThat(firstDigits).hasSize(10).contains('0');
    }

    @Test
    void refusesLengthsOutsideTheContract() {
        assertThatThrownBy(() -> codes.newCode(3)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codes.newCode(9)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void saltIsRandomAndSixteenBytes() {
        byte[] first = codes.newSalt();
        byte[] second = codes.newSalt();
        assertThat(first).hasSize(OtpCodes.SALT_BYTES);
        assertThat(second).hasSize(OtpCodes.SALT_BYTES).isNotEqualTo(first);
    }

    @Test
    void hashIsSha256OfTheSaltedCodeAndDependsOnTheSalt() {
        byte[] salt = codes.newSalt();
        byte[] hash = OtpCodes.hash(salt, "004217");

        assertThat(hash).hasSize(OtpCodes.HASH_BYTES).isEqualTo(OtpCodes.hash(salt, "004217"));
        assertThat(OtpCodes.hash(codes.newSalt(), "004217")).isNotEqualTo(hash);
        assertThat(new String(hash, java.nio.charset.StandardCharsets.ISO_8859_1)).doesNotContain("004217");
    }

    @Test
    void matchesOnlyTheExactCode() {
        byte[] salt = codes.newSalt();
        byte[] hash = OtpCodes.hash(salt, "004217");

        assertThat(OtpCodes.matches(salt, hash, "004217")).isTrue();
        assertThat(OtpCodes.matches(salt, hash, "004218")).isFalse();
        assertThat(OtpCodes.matches(salt, hash, "04217")).isFalse();
        assertThat(OtpCodes.matches(salt, hash, "0042170")).isFalse();
        assertThat(OtpCodes.matches(codes.newSalt(), hash, "004217")).isFalse();
    }

    @Test
    void retryAfterIsRoundedUpToTheSecondAndAtLeastOne() {
        assertThat(OtpException.seconds(Duration.ofMillis(1))).isEqualTo(1);
        assertThat(OtpException.seconds(Duration.ofMillis(1000))).isEqualTo(1);
        assertThat(OtpException.seconds(Duration.ofMillis(1001))).isEqualTo(2);
        assertThat(OtpException.seconds(Duration.ofMinutes(15))).isEqualTo(900);
        assertThat(OtpException.seconds(Duration.ZERO)).isEqualTo(1);
        assertThat(OtpException.seconds(Duration.ofSeconds(-5))).isEqualTo(1);
    }
}
