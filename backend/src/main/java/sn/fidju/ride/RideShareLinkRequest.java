package sn.fidju.ride;

/** Corps facultatif de {@code createRideShareLink} (schéma {@code RideShareLinkCreate}). */
record RideShareLinkRequest(String recipientPhone) {

    /** Le numéro du proche n'entre jamais dans un journal. */
    @Override
    public String toString() {
        return "RideShareLinkRequest[masqué]";
    }
}
