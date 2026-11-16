package sn.fidju.notification;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import sn.fidju.shared.PhoneNumber;

/**
 * Politique d'envoi devant toute passerelle SMS réelle, c'est-à-dire dès que {@code fidju.notification.sms.provider}
 * n'est pas {@code fake} (ADR 0062, décision 4).
 *
 * <p>Refus par défaut : liste absente ou vide, ou plafond absent, aucun envoi. Sinon le numéro doit figurer dans la
 * liste et le plafond du jour ({@code Africa/Dakar}) ne pas être atteint. Tout refus est journalisé avec seulement les
 * deux derniers chiffres du numéro, jamais le code (que la politique ne reçoit pas).
 *
 * <p>Le compteur est en mémoire, pour un seul nœud : il repart de zéro au redémarrage du cœur. Pas de migration.
 */
@Component
@EnableConfigurationProperties(SmsProperties.class)
@ConditionalOnExpression("!'${fidju.notification.sms.provider:fake}'.equalsIgnoreCase('fake')")
class RestrictedSmsSendPolicy implements SmsSendPolicy {

    private static final Logger log = LoggerFactory.getLogger(RestrictedSmsSendPolicy.class);
    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");

    private final Clock clock;
    private final Set<String> allowed;
    private final Integer dailyCap;

    private LocalDate day;
    private int sentToday;

    RestrictedSmsSendPolicy(SmsProperties properties, Clock clock) {
        this.clock = clock;
        this.allowed = parse(properties.allowedNumbers());
        this.dailyCap = properties.dailyCap();
        if (allowed.isEmpty()) {
            log.warn(
                    "{} est vide : aucun SMS réel ne sera envoyé (FIDJU_NOTIFICATION_SMS_ALLOWED_NUMBERS).",
                    SmsProperties.ALLOWED_NUMBERS);
        }
        if (dailyCap == null) {
            log.warn(
                    "{} n'est pas configuré : aucun SMS réel ne sera envoyé (FIDJU_NOTIFICATION_SMS_DAILY_CAP).",
                    SmsProperties.DAILY_CAP);
        }
    }

    @Override
    public synchronized void authorize(PhoneNumber recipient) {
        if (allowed.isEmpty() || dailyCap == null) {
            throw refuse("configuration absente", recipient);
        }
        if (!allowed.contains(recipient.value())) {
            throw refuse("numéro hors liste", recipient);
        }
        LocalDate today = LocalDate.ofInstant(clock.instant(), DAKAR);
        if (!today.equals(day)) {
            day = today;
            sentToday = 0;
        }
        if (sentToday >= dailyCap) {
            throw refuse("plafond quotidien atteint", recipient);
        }
        sentToday++;
    }

    private static SmsDeliveryException refuse(String reason, PhoneNumber recipient) {
        String value = recipient.value();
        // Au plus les deux derniers chiffres ; ni le numéro ni le code.
        log.warn(
                "Envoi de SMS réel refusé ({}) : numéro se terminant par {}.",
                reason,
                value.substring(value.length() - 2));
        return new SmsDeliveryException();
    }

    private static Set<String> parse(String list) {
        Set<String> numbers = new HashSet<>();
        if (list == null || list.isBlank()) {
            return numbers;
        }
        String[] entries = list.split(",", -1);
        for (int i = 0; i < entries.length; i++) {
            String entry = entries[i].trim();
            if (entry.isEmpty() && i == entries.length - 1) {
                continue; // virgule finale tolérée
            }
            if (!PhoneNumber.isValid(entry)) {
                // Ni la valeur ni la liste dans le message : numéros de testeurs.
                throw new IllegalStateException(SmsProperties.ALLOWED_NUMBERS + " : l'entrée n° " + (i + 1)
                        + " n'est pas au format +221 suivi de 9 chiffres.");
            }
            numbers.add(entry);
        }
        return numbers;
    }
}
