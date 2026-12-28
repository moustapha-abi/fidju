package sn.fidju.tracking;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Nombres d'actions par type : un type sans action n'y figure pas. Toujours dans l'ordre de {@link HeldDriverActionType},
 * gardés en {@code jsonb} dans le registre des alertes.
 */
record HeldDriverActionCounts(Map<HeldDriverActionType, Integer> byType) {

    static final HeldDriverActionCounts NONE = new HeldDriverActionCounts(Map.of());

    private static final ObjectMapper MAPPER = new ObjectMapper();

    HeldDriverActionCounts {
        Map<HeldDriverActionType, Integer> copy = new EnumMap<>(HeldDriverActionType.class);
        byType.forEach((type, count) -> {
            if (count > 0) {
                copy.put(type, count);
            }
        });
        byType = Collections.unmodifiableMap(copy);
    }

    boolean isEmpty() {
        return byType.isEmpty();
    }

    /** Nombre d'actions de ce type, zéro s'il n'y figure pas. */
    int count(HeldDriverActionType type) {
        return byType.getOrDefault(type, 0);
    }

    /** Somme type par type, bornée au plus grand {@code int32} du contrat. */
    HeldDriverActionCounts plus(HeldDriverActionCounts other) {
        Map<HeldDriverActionType, Integer> sum = new EnumMap<>(HeldDriverActionType.class);
        sum.putAll(byType);
        other.byType.forEach((type, count) ->
                sum.merge(type, count, (a, b) -> (int) Math.min((long) a + b, Integer.MAX_VALUE)));
        return new HeldDriverActionCounts(sum);
    }

    /** Liste du schéma {@code HeldDriverActionCount}. */
    List<Item> items() {
        return byType.entrySet().stream()
                .map(entry -> new Item(entry.getKey(), entry.getValue()))
                .toList();
    }

    String json() {
        try {
            return MAPPER.writeValueAsString(byType);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    static HeldDriverActionCounts fromJson(String json) {
        try {
            return new HeldDriverActionCounts(
                    MAPPER.readValue(json, new TypeReference<Map<HeldDriverActionType, Integer>>() {}));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Comptes d'actions illisibles.", e);
        }
    }

    /** Schéma {@code HeldDriverActionCount} du contrat. */
    record Item(HeldDriverActionType type, Integer count) {}
}
