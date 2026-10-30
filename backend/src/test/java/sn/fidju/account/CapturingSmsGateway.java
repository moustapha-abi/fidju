package sn.fidju.account;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import sn.fidju.notification.LoginCode;
import sn.fidju.notification.SmsGateway;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Faux fournisseur de test : garde en mémoire les codes « envoyés », pour que le test les saisisse. Simule aussi une
 * panne du fournisseur ({@link #failNextSend}) : le code reçu est gardé à part ({@link #failedCodes}), puis l'envoi
 * lève l'exception donnée.
 */
final class CapturingSmsGateway implements SmsGateway {

    record SentCode(PhoneNumber recipient, String digits, Language language) {

        @Override
        public String toString() {
            return "SentCode[" + recipient + "]";
        }
    }

    private final List<SentCode> sent = new CopyOnWriteArrayList<>();
    private final List<String> failedCodes = new CopyOnWriteArrayList<>();
    private final AtomicReference<Throwable> nextFailure = new AtomicReference<>();

    @Override
    public void sendLoginCode(PhoneNumber recipient, LoginCode code, Language language) {
        Throwable failure = nextFailure.getAndSet(null);
        if (failure != null) {
            failedCodes.add(code.digits());
            CapturingSmsGateway.<RuntimeException>sneakyThrow(failure);
        }
        sent.add(new SentCode(recipient, code.digits(), language));
    }

    /**
     * Le prochain envoi échoue avec {@code failure}, sans rien « envoyer ». L'exception est levée telle quelle, même
     * contrôlée, comme peut le faire une bibliothèque cliente qui ne la déclare pas.
     */
    void failNextSend(Throwable failure) {
        nextFailure.set(failure);
    }

    /** Chiffres des codes dont l'envoi a échoué. */
    List<String> failedCodes() {
        return List.copyOf(failedCodes);
    }

    List<SentCode> sent() {
        return List.copyOf(sent);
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
        failedCodes.clear();
        nextFailure.set(null);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneakyThrow(Throwable failure) throws T {
        throw (T) failure;
    }
}
