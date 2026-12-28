package sn.fidju.driver;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Stockage des pièces du dossier chauffeur (préfixe {@code fidju.driver.documents}).
 *
 * @param encryptionKey clé AES de 256 bits en Base64 (variable {@code FIDJU_DRIVER_DOCUMENTS_ENCRYPTION_KEY}). Secret :
 *     aucune valeur dans le dépôt. Vide : le cœur démarre, mais aucune pièce ne peut être enregistrée ni relue
 * @param maxFileSize taille maximale d'un fichier. Valeur technique PROVISOIRE (5 Mo), pas une règle décidée
 * @param maxImagePixels plafond de largeur × hauteur d'une image, contrôlé avant son décodage. Valeur technique
 *     PROVISOIRE (16 mégapixels), pas une règle métier
 * @param maxImageMemory budget des pixels décodés d'une image (profondeur annoncée et copie de rotation comprises),
 *     contrôlé avant son décodage. Valeur technique PROVISOIRE (96 Mo), à revoir avec la mémoire du cœur
 * @param imageWaitTimeout attente maximale derrière le traitement d'une autre image, une seule étant traitée à la
 *     fois ; au-delà, {@code 503}. Valeur technique PROVISOIRE (10 secondes)
 */
@ConfigurationProperties("fidju.driver.documents")
record DriverDocumentProperties(
        String encryptionKey,
        @DefaultValue("5MB") DataSize maxFileSize,
        @DefaultValue("16000000") long maxImagePixels,
        @DefaultValue("96MB") DataSize maxImageMemory,
        @DefaultValue("10s") Duration imageWaitTimeout) {

    /** Plafond technique : la limite du conteneur ({@code spring.servlet.multipart.max-file-size}). */
    static final DataSize CEILING = DataSize.ofMegabytes(10);

    DriverDocumentProperties {
        if (maxFileSize == null || maxFileSize.toBytes() < 1 || maxFileSize.compareTo(CEILING) > 0) {
            throw new IllegalArgumentException(
                    "fidju.driver.documents.max-file-size doit être compris entre 1 octet et 10MB.");
        }
        if (maxImagePixels < 1) {
            throw new IllegalArgumentException("fidju.driver.documents.max-image-pixels doit être positif.");
        }
        if (maxImageMemory == null || maxImageMemory.toBytes() < 1) {
            throw new IllegalArgumentException("fidju.driver.documents.max-image-memory doit être positif.");
        }
        if (imageWaitTimeout == null || imageWaitTimeout.isNegative()) {
            throw new IllegalArgumentException(
                    "fidju.driver.documents.image-wait-timeout ne peut pas être négatif.");
        }
    }

    /** La clé n'est jamais écrite dans un journal. */
    @Override
    public String toString() {
        return "DriverDocumentProperties[maxFileSize=" + maxFileSize + ", maxImagePixels=" + maxImagePixels
                + ", maxImageMemory=" + maxImageMemory + ", imageWaitTimeout=" + imageWaitTimeout + "]";
    }
}
