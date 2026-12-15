package sn.fidju.keycloak.ticket;

/** Mémoire des tickets déjà présentés (usage unique). */
@FunctionalInterface
public interface ReplayGuard {

    /**
     * Enregistre le jti de façon atomique.
     *
     * @param ttlSeconds durée de conservation, au moins jusqu'à la fin de validité du ticket, tolérance comprise
     * @return vrai pour le seul premier appelant ; faux si le jti était déjà enregistré
     */
    boolean firstUse(String jti, long ttlSeconds);
}
