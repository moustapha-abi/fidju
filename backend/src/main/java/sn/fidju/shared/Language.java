package sn.fidju.shared;

import java.util.Arrays;

/** Langue de l'interface, des notifications et des SMS (schéma {@code Language} du contrat). */
public enum Language {
    FR("fr"),
    WO("wo");

    private final String code;

    Language(String code) {
        this.code = code;
    }

    /** Valeur du contrat ({@code fr}, {@code wo}). */
    public String code() {
        return code;
    }

    /**
     * @throws IllegalArgumentException valeur absente du contrat
     */
    public static Language fromCode(String code) {
        return Arrays.stream(values())
                .filter(language -> language.code.equals(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Langue attendue : fr ou wo."));
    }
}
