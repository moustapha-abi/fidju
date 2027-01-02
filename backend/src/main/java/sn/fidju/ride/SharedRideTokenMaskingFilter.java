package sn.fidju.ride;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Retire le jeton de partage du chemin avant tout autre traitement (contrat, {@code getSharedRide} : « le jeton du
 * chemin est masqué dans les journaux d'accès et d'application » ; ADR 0097).
 *
 * <p>Premier filtre de la chaîne : ce qui suit (sécurité, Spring MVC, erreurs, mesures) ne voit que
 * {@code /api/v1/shared-rides/masque}, quel que soit son niveau de journal ; le jeton est posé en attribut de requête,
 * lu par {@link SharedRideController}. Tout ce qui suit le préfixe est masqué, quelle que soit la méthode : un lien
 * recopié avec un caractère en trop n'est pas écrit non plus.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class SharedRideTokenMaskingFilter extends OncePerRequestFilter {

    static final String TOKEN_ATTRIBUTE = SharedRideTokenMaskingFilter.class.getName() + ".TOKEN";

    private static final String PREFIX = "/api/v1/shared-rides/";

    static final String MASK = "masque";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String uri = request.getRequestURI();
        String start = request.getContextPath() + PREFIX;
        if (!uri.startsWith(start) || uri.length() == start.length()) {
            chain.doFilter(request, response);
            return;
        }
        request.setAttribute(TOKEN_ATTRIBUTE, uri.substring(start.length()));
        chain.doFilter(new Masked(request, start + MASK), response);
    }

    /** La même requête, dont aucune lecture du chemin ne rend le jeton. */
    private static final class Masked extends HttpServletRequestWrapper {

        private final String uri;

        Masked(HttpServletRequest request, String uri) {
            super(request);
            this.uri = uri;
        }

        @Override
        public String getRequestURI() {
            return uri;
        }

        @Override
        public StringBuffer getRequestURL() {
            StringBuffer url = new StringBuffer().append(getScheme()).append("://").append(getServerName());
            return url.append(':').append(getServerPort()).append(uri);
        }

        @Override
        public String getServletPath() {
            String path = super.getServletPath();
            return path == null || path.isEmpty() ? path : uri.substring(getContextPath().length());
        }

        @Override
        public String getPathInfo() {
            return null;
        }
    }
}
