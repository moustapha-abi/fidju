package sn.fidju.notification;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import sn.fidju.payment.ReceiptQueries.SmsReceipt;
import sn.fidju.payment.ReceiptSmsChannel;

/**
 * Textes saisis du SMS de reçu ({@link ReceiptSmsProperties}). Chaque texte saisi est contrôlé au démarrage, emplacements
 * remplis avec des valeurs d'exemple de longueur maximale usuelle : un texte hors de {@link SmsAlphabet} (accent,
 * emplacement inconnu, plus de 160 caractères) empêche le démarrage.
 */
@Component
@EnableConfigurationProperties(ReceiptSmsProperties.class)
class ReceiptSmsTexts implements ReceiptSmsChannel {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(DAKAR);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm").withZone(DAKAR);

    /** Numéro de reçu de 36 caractères et montant de 6 chiffres : la place à réserver dans un texte. */
    private static final SmsReceipt SAMPLE = new SmsReceipt(
            "00000000-0000-0000-0000-000000000000", Instant.parse("2026-12-31T23:59:00Z"), 999_999L, "CASH");

    private final Map<String, String> templates = new HashMap<>();

    ReceiptSmsTexts(ReceiptSmsProperties properties) {
        add("CASH", "text-cash", properties.textCash());
        add("WAVE", "text-wave", properties.textWave());
    }

    private void add(String method, String key, String template) {
        if (template == null || template.isBlank()) {
            return;
        }
        try {
            SmsAlphabet.requireSendable(fill(template, SAMPLE));
        } catch (IllegalArgumentException e) {
            // Le message de l'alphabet ne cite que la position et le point de code, jamais le texte.
            throw new IllegalStateException("fidju.notification.sms.receipt." + key + " : " + e.getMessage());
        }
        templates.put(method, template);
    }

    @Override
    public boolean isOpen(String paymentMethod) {
        return templates.containsKey(paymentMethod);
    }

    /** Texte du SMS de ce reçu, vide si aucun texte n'est saisi pour son mode. */
    Optional<String> forReceipt(SmsReceipt receipt) {
        return Optional.ofNullable(templates.get(receipt.paymentMethod())).map(template -> fill(template, receipt));
    }

    private static String fill(String template, SmsReceipt receipt) {
        return template
                .replace("{receiptNumber}", receipt.receiptNumber())
                .replace("{date}", DATE.format(receipt.paidAt()))
                .replace("{time}", TIME.format(receipt.paidAt()))
                .replace("{amountXof}", Long.toString(receipt.amountPaidXof()));
    }
}
