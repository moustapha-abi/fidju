package sn.fidju.shared;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.web.util.UriUtils;

/**
 * Reconnaissance du chemin {@code /api/v1/shared-rides/...}, dont la suite est le jeton d'un lien de partage. Une seule
 * règle pour le masquage du jeton (module {@code ride}) et la limite de débit (module {@code account}).
 *
 * <p>Comme la sécurité et Spring MVC, elle compare chaque segment <strong>décodé</strong>, sans ses paramètres
 * ({@code ;...}) : {@code /api/v1/shared-r%69des/...} désigne la même route. Les segments vides ou {@code .} sont aussi
 * passés : le pare-feu de la sécurité refuse ces chemins, mais leur jeton ne doit pas être écrit pour autant.
 */
public final class SharedRidePath {

    /** Chemin de la route sous sa forme exacte, sans le jeton. */
    public static final String PREFIX = "/api/v1/shared-rides/";

    private static final List<String> SEGMENTS = List.of("api", "v1", "shared-rides");

    private SharedRidePath() {}

    /**
     * @param requestUri chemin brut de la requête, contexte compris
     * @param contextPath contexte de l'application, vide à la racine
     * @return position du premier caractère qui suit le préfixe dans {@code requestUri}, ou {@code -1} si le chemin n'est
     *     pas celui d'un suivi partagé ou si rien ne suit le préfixe
     */
    public static int tokenStart(String requestUri, String contextPath) {
        int length = requestUri.length();
        int position = requestUri.startsWith(contextPath) ? contextPath.length() : 0;
        for (String expected : SEGMENTS) {
            String segment;
            int end;
            do {
                if (position >= length || requestUri.charAt(position) != '/') {
                    return -1;
                }
                end = requestUri.indexOf('/', position + 1);
                if (end < 0) {
                    end = length;
                }
                segment = value(requestUri.substring(position + 1, end));
                position = end;
            } while (segment.isEmpty() || segment.equals("."));
            if (!expected.equals(segment)) {
                return -1;
            }
        }
        // position est sur la barre qui suit le préfixe, ou à la fin du chemin.
        return position + 1 < length ? position + 1 : -1;
    }

    /** Segment tel que le compare la sécurité ; un encodage invalide reste tel quel et ne correspond à rien. */
    private static String value(String rawSegment) {
        int parameters = rawSegment.indexOf(';');
        String segment = parameters < 0 ? rawSegment : rawSegment.substring(0, parameters);
        try {
            return UriUtils.decode(segment, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return segment;
        }
    }
}
