package sn.fidju.pricing;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Règles de saisie des codes promotionnels, reprises des schémas {@code PromoCodeCreate} et {@code PromoCodeUpdate} du
 * contrat, sans base ni Spring. Le corps est lu comme un nœud JSON : aucune conversion implicite (un texte, un décimal
 * ou un booléen à la place d'un entier est refusé). Aucun message ne recopie une valeur reçue.
 */
final class PromoCodeRules {

    static final String FIXED_AMOUNT = "FIXED_AMOUNT";
    static final String PERCENTAGE = "PERCENTAGE";
    static final int CODE_MIN_LENGTH = 6;
    static final int CODE_MAX_LENGTH = 30;
    /** Pas de course gratuite : un pourcentage de 100 est refusé. */
    static final int PERCENT_MAX = 99;
    static final int DESCRIPTION_MAX_LENGTH = 200;

    private static final Pattern CODE =
            Pattern.compile("[A-Za-z0-9-]{" + CODE_MIN_LENGTH + "," + CODE_MAX_LENGTH + "}");

    /** Champs de {@code PromoCodeUpdate}. */
    private static final List<String> UPDATABLE = List.of(
            "description",
            "discountAmountXof",
            "discountPercent",
            "validFrom",
            "validUntil",
            "maxTotalUses",
            "maxUsesPerPassenger",
            "active");

    private PromoCodeRules() {}

    /** Code enregistré : en majuscules. */
    static String normalize(String code) {
        return code.toUpperCase(Locale.ROOT);
    }

    /** Vrai si le texte a la forme d'un code (casse indifférente). */
    static boolean isCode(String value) {
        return CODE.matcher(value).matches();
    }

    /**
     * Corps {@code PromoCodeCreate} : valeurs contrôlées, code en majuscules, actif si {@code active} est absent. Un
     * champ présent à {@code null} est refusé (aucun champ de ce schéma n'est annulable).
     */
    static PromoCode.State draft(JsonNode body) {
        requireObject(body);
        String code = text(body.get("code"), "code");
        if (!isCode(code)) {
            throw PricingException.invalid(
                    "code", "Le code compte de 6 à 30 caractères : lettres sans accent, chiffres et tirets.");
        }
        String type = text(body.get("discountType"), "discountType");
        if (!type.equals(FIXED_AMOUNT) && !type.equals(PERCENTAGE)) {
            throw PricingException.invalid("discountType", "Le type de réduction est FIXED_AMOUNT ou PERCENTAGE.");
        }
        Long amount = body.has("discountAmountXof") ? amount(body.get("discountAmountXof")) : null;
        Integer percent = body.has("discountPercent") ? percent(body.get("discountPercent")) : null;
        PromoCode.State state = new PromoCode.State(
                normalize(code),
                body.has("description") ? description(text(body.get("description"), "description")) : null,
                type,
                amount,
                percent,
                instant(body.get("validFrom"), "validFrom"),
                body.has("validUntil") ? instant(body.get("validUntil"), "validUntil") : null,
                body.has("maxTotalUses") ? positive(body.get("maxTotalUses"), "maxTotalUses") : null,
                body.has("maxUsesPerPassenger")
                        ? positive(body.get("maxUsesPerPassenger"), "maxUsesPerPassenger")
                        : null,
                !body.has("active") || bool(body.get("active")));
        return coherent(state);
    }

    /**
     * Corps {@code PromoCodeUpdate} : champs présents et contrôlés, dans l'ordre du schéma ; une valeur {@code null}
     * efface un champ annulable. Au moins un champ modifiable est attendu ; les autres champs sont ignorés.
     */
    static Map<String, Object> changes(JsonNode body) {
        requireObject(body);
        Map<String, Object> changes = new LinkedHashMap<>();
        for (String field : UPDATABLE) {
            JsonNode value = body.get(field);
            if (value == null) {
                continue;
            }
            changes.put(field, switch (field) {
                case "description" -> value.isNull() ? null : description(text(value, field));
                case "discountAmountXof" -> amount(value);
                case "discountPercent" -> percent(value);
                case "validFrom" -> instant(value, field);
                case "validUntil" -> value.isNull() ? null : instant(value, field);
                case "active" -> bool(value);
                default -> value.isNull() ? null : positive(value, field);
            });
        }
        if (changes.isEmpty()) {
            throw PricingException.invalid(null, "Aucun champ modifiable dans la requête.");
        }
        return Collections.unmodifiableMap(changes);
    }

    /** État après application des champs de {@link #changes} à l'état en vigueur, puis contrôle de cohérence. */
    static PromoCode.State apply(PromoCode.State current, Map<String, Object> changes) {
        return coherent(new PromoCode.State(
                current.code(),
                value(changes, "description", current.description()),
                current.discountType(),
                value(changes, "discountAmountXof", current.discountAmountXof()),
                value(changes, "discountPercent", current.discountPercent()),
                value(changes, "validFrom", current.validFrom()),
                value(changes, "validUntil", current.validUntil()),
                value(changes, "maxTotalUses", current.maxTotalUses()),
                value(changes, "maxUsesPerPassenger", current.maxUsesPerPassenger()),
                value(changes, "active", current.active())));
    }

    /**
     * Pas de course gratuite : un montant fixe reste strictement inférieur au tarif en vigueur. Contrôlé à la création
     * et quand la réduction change, pas quand le tarif baisse ensuite.
     *
     * @param priceXof tarif en vigueur, en XOF
     */
    static void requireAmountBelowFare(Long discountAmountXof, long priceXof) {
        if (discountAmountXof != null && discountAmountXof >= priceXof) {
            throw PricingException.invalid(
                    "discountAmountXof", "La réduction doit être inférieure au prix de la course.");
        }
    }

    /** Vrai si le code est actif et dans sa période de validité (début inclus, fin exclue). */
    static boolean isRunning(PromoCode code, Instant now) {
        return code.active()
                && !now.isBefore(code.validFrom())
                && (code.validUntil() == null || now.isBefore(code.validUntil()));
    }

    /** Vrai si le nombre total d'usages du code est atteint. */
    static boolean isExhausted(PromoCode code) {
        return code.maxTotalUses() != null && code.usageCount() >= code.maxTotalUses();
    }

    /** Vrai si un passager qui a déjà {@code uses} usages de ce code ne peut plus l'utiliser. */
    static boolean passengerLimitReached(PromoCode code, int uses) {
        return code.maxUsesPerPassenger() != null && uses >= code.maxUsesPerPassenger();
    }

    /**
     * Réduction du code sur une course au prix {@code priceXof}, en XOF entiers (contrat, tag {@code pricing}) : un
     * pourcentage est arrondi au franc inférieur ; un montant fixe est ramené sous le prix. Au plus {@code priceXof - 1}
     * : pas de course gratuite.
     */
    static long discountXof(PromoCode code, long priceXof) {
        long discount;
        if (code.discountType().equals(FIXED_AMOUNT)) {
            discount = code.discountAmountXof();
        } else {
            int percent = code.discountPercent();
            // Découpage en centaines : exact, et sans dépassement de capacité quel que soit le prix.
            discount = priceXof / 100 * percent + priceXof % 100 * percent / 100;
        }
        return Math.max(0L, Math.min(discount, priceXof - 1));
    }

    /** La valeur de la réduction suit son type ; la fin de validité, exclue, suit strictement le début. */
    private static PromoCode.State coherent(PromoCode.State state) {
        boolean fixed = state.discountType().equals(FIXED_AMOUNT);
        if (fixed && state.discountPercent() != null) {
            throw PricingException.invalid("discountPercent", "Un code à montant fixe n'a pas de pourcentage.");
        }
        if (!fixed && state.discountAmountXof() != null) {
            throw PricingException.invalid("discountAmountXof", "Un code en pourcentage n'a pas de montant.");
        }
        if (fixed && state.discountAmountXof() == null) {
            throw PricingException.invalid("discountAmountXof", "Le champ discountAmountXof est obligatoire.");
        }
        if (!fixed && state.discountPercent() == null) {
            throw PricingException.invalid("discountPercent", "Le champ discountPercent est obligatoire.");
        }
        if (state.validUntil() != null && !state.validUntil().isAfter(state.validFrom())) {
            throw PricingException.invalid("validUntil", "La fin de validité doit suivre le début.");
        }
        return state;
    }

    @SuppressWarnings("unchecked")
    private static <T> T value(Map<String, Object> changes, String field, T current) {
        return changes.containsKey(field) ? (T) changes.get(field) : current;
    }

    private static void requireObject(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw PricingException.invalid(null, "Un objet JSON est attendu.");
        }
    }

    private static String text(JsonNode value, String field) {
        if (value == null || !value.isTextual()) {
            throw PricingException.invalid(field, "Le champ " + field + " doit être un texte.");
        }
        return value.textValue();
    }

    private static String description(String value) {
        if (value.codePointCount(0, value.length()) > DESCRIPTION_MAX_LENGTH || value.indexOf('\0') >= 0) {
            throw PricingException.invalid(
                    "description", "La description compte 200 caractères au plus, sans caractère nul.");
        }
        return value;
    }

    private static Long amount(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 1) {
            throw PricingException.invalid(
                    "discountAmountXof", "La réduction doit être un nombre entier de francs CFA, au moins 1.");
        }
        return value.longValue();
    }

    private static Integer percent(JsonNode value) {
        if (!value.isIntegralNumber()
                || !value.canConvertToInt()
                || value.intValue() < 1
                || value.intValue() > PERCENT_MAX) {
            throw PricingException.invalid("discountPercent", "Le pourcentage doit être un entier de 1 à 99.");
        }
        return value.intValue();
    }

    private static Integer positive(JsonNode value, String field) {
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 1) {
            throw PricingException.invalid(field, "Le champ " + field + " doit être un entier, au moins 1.");
        }
        return value.intValue();
    }

    private static Boolean bool(JsonNode value) {
        if (!value.isBoolean()) {
            throw PricingException.invalid("active", "Le champ active doit être true ou false.");
        }
        return value.booleanValue();
    }

    /** Date et heure RFC 3339 avec décalage, année sur quatre chiffres, à la milliseconde. */
    private static Instant instant(JsonNode value, String field) {
        String text = text(value, field);
        try {
            OffsetDateTime parsed = OffsetDateTime.parse(text);
            if (parsed.getYear() >= 1 && parsed.getYear() <= 9998) {
                return parsed.toInstant().truncatedTo(ChronoUnit.MILLIS);
            }
        } catch (DateTimeParseException e) {
            // Refusé ci-dessous, sans recopier la valeur reçue.
        }
        throw PricingException.invalid(field, "Le champ " + field + " doit être une date et une heure avec fuseau.");
    }
}
