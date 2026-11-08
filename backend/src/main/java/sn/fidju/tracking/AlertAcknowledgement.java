package sn.fidju.tracking;

/**
 * Corps {@code AlertAcknowledgement} de {@code acknowledgeAlert}, contrôlé. Le commentaire est un texte libre saisi au
 * back-office, qui peut contenir des données personnelles : {@link #toString()} ne le montre pas, et il n'est jamais
 * journalisé ni recopié dans un message d'erreur.
 *
 * @param comment commentaire retenu, {@code null} s'il n'y en a pas
 */
record AlertAcknowledgement(String comment) {

    static final String COMMENT_FIELD = "comment";

    /** {@code AlertAcknowledgement.comment} : au plus 1000 caractères ({@code maxLength} du contrat). */
    static final int COMMENT_MAX_LENGTH = 1000;

    /** Accusé de réception sans commentaire (corps absent ou sans {@code comment}). */
    static final AlertAcknowledgement NONE = new AlertAcknowledgement(null);

    /**
     * Commentaire reçu, contrôlé : facultatif, au plus {@value #COMMENT_MAX_LENGTH} caractères (comptés en caractères
     * Unicode, comme {@code maxLength} et la colonne {@code varchar(1000)}), sans caractère de contrôle autre que la
     * tabulation et les fins de ligne. Un commentaire vide ou fait seulement d'espaces est tenu pour absent : même règle
     * que le commentaire de la validation d'une remise de caisse (module {@code driver}).
     *
     * @throws AlertException {@code 400 VALIDATION_ERROR} sur {@code comment}
     */
    static AlertAcknowledgement of(String comment) {
        String kept = comment == null || comment.isBlank() ? null : comment;
        if (kept == null) {
            return NONE;
        }
        if (kept.codePointCount(0, kept.length()) > COMMENT_MAX_LENGTH) {
            throw AlertException.invalid(
                    COMMENT_FIELD, "Le commentaire ne doit pas dépasser " + COMMENT_MAX_LENGTH + " caractères.");
        }
        if (kept.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\t' && c != '\n' && c != '\r')) {
            throw AlertException.invalid(COMMENT_FIELD, "Le commentaire contient un caractère de contrôle non autorisé.");
        }
        return new AlertAcknowledgement(kept);
    }

    /**
     * Forme canonique de la requête pour l'empreinte de la clé d'idempotence : le commentaire est précédé de sa longueur,
     * pour qu'aucun texte ne puisse en imiter un autre ; {@code -} pour absent. L'empreinte est un SHA-256, jamais
     * mémorisée en clair.
     */
    String fingerprint() {
        return "comment=" + (comment == null ? "-" : comment.length() + ":" + comment);
    }

    @Override
    public String toString() {
        return "AlertAcknowledgement[commentaire " + (comment == null ? "absent" : "masqué") + "]";
    }
}
