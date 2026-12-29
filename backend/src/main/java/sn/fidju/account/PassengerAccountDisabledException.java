package sn.fidju.account;

/** Compte passager désactivé pendant le traitement de la requête : {@code 403 ACCOUNT_DISABLED}, jamais mémorisé. */
public class PassengerAccountDisabledException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    PassengerAccountDisabledException() {
        super("Ce compte est désactivé.");
    }
}
