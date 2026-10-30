package sn.fidju.account;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import sn.fidju.notification.LoginCode;
import sn.fidju.notification.SmsGateway;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Faux fournisseur de test : garde en mémoire les codes « envoyés », pour que le test les saisisse. Peut aussi échouer
 * au prochain envoi ({@link #failNextSendWith}), en gardant le code qu'il n'a pas envoyé.
 */
final class CapturingSmsGateway implements SmsGateway {

    record SentCode(PhoneNumber recipient, String digits, Language language) {

        @Override
        public String toString() {
            return "SentCode[" + recipient + "]";
        }
    }

    private final List<SentCode> sent = new CopyOnWriteArrayList<>();
    private final List<SentCode> failed = new CopyOnWriteArrayList<>();
    private final AtomicReference<Throwable> nextFailure = new AtomicReference<>();

    @Override
    public void sendLoginCode(PhoneNumber recipient, LoginCode code, Language language) {
        Throwable failure = nextFailure.getAndSet(null);
        if (failure != null) {
            failed.add(new SentCode(recipient, code.digits(), language));
            CapturingSmsGateway.<RuntimeException>sneakyThrow(failure);
        }
        sent.add(new SentCode(recipient, code.digits(), language));
    }

    /**
     * Le prochain envoi lève {@code failure}, telle quelle, même s'il s'agit d'une exception contrôlée (comme peut le
     * faire une bibliothèque cliente qui ne la déclare pas).
     */
    void failNextSendWith(Throwable failure) {
        nextFailure.set(failure);
    }

    List<SentCode> sent() {
        return List.copyOf(sent);
    }

    /** Envois qui ont échoué, avec le code qui n'a pas été envoyé. */
    List<SentCode> failed() {
        return List.copyOf(failed);
    }

    /** Chiffres du dernier code envoyé. */
    String lastCode() {
        if (sent.isEmpty()) {
            throw new IllegalStateException("Aucun code envoyé.");
        }
        return sent.get(sent.size() - 1).digits();
    }

    void clear() {
        sent.clear();
        failed.clear();
        nextFailure.set(null);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneakyThrow(Throwable failure) throws T {
        throw (T) failure;
    }
}
