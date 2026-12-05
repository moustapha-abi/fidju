package sn.fidju.account;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Double de test de la SPI {@link OtpSender} : garde en mémoire les codes « envoyés », pour que le test les saisisse. Simule aussi une
 * panne du fournisseur ({@link #failNextSend}) : le code reçu est gardé à part ({@link #failedCodes}), puis l'envoi
 * lève l'exception donnée.
 *
 * <p>L'envoi est asynchrone (ADR 0076, décision 1) : les lectures ({@link #sent}, {@link #failedCodes}, {@link
 * #lastCode}, {@link #clear}) attendent d'abord que l'exécuteur d'envoi soit au repos ({@link #settleWith}, branché par
 * {@link OtpTestConfiguration}). {@link #sentWithoutWaiting} lit sans attendre. Les noms des fils qui envoient sont
 * gardés ({@link #sendThreadNames}) : aucun envoi ne doit s'exécuter dans le fil d'une requête.
 */
final class CapturingOtpSender implements OtpSender {

    record SentCode(PhoneNumber recipient, String digits, Language language) {

        @Override
        public String toString() {
            return "SentCode[" + recipient + "]";
        }
    }

    private final List<SentCode> sent = new CopyOnWriteArrayList<>();
    private final List<String> failedCodes = new CopyOnWriteArrayList<>();
    private final AtomicReference<Throwable> nextFailure = new AtomicReference<>();
    private final AtomicBoolean refuseNext = new AtomicBoolean();
    private final List<String> sendThreadNames = new CopyOnWriteArrayList<>();
    private volatile long sendDelayMillis;
    private volatile Runnable settler = () -> {};

    /** Attente de fin des envois en cours, appelée avant chaque lecture. */
    void settleWith(Runnable settler) {
        this.settler = settler;
    }

    private void settle() {
        settler.run();
    }

    /** Simule un fournisseur lent : chaque envoi attend ce délai ({@code 0} pour le retirer). */
    void delaySends(long millis) {
        sendDelayMillis = millis;
    }

    /** Tout numéro est autorisé, sauf si {@link #refuseNextAuthorization} a été appelée (la politique réelle est dans {@code notification}). */
    @Override
    public void authorize(PhoneNumber recipient) {
        if (refuseNext.getAndSet(false)) {
            throw new OtpSendException();
        }
    }

    @Override
    public void sendLoginCode(PhoneNumber recipient, LoginCode code, Language language) {
        sendThreadNames.add(Thread.currentThread().getName());
        if (sendDelayMillis > 0) {
            try {
                Thread.sleep(sendDelayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        Throwable failure = nextFailure.getAndSet(null);
        if (failure != null) {
            failedCodes.add(code.digits());
            CapturingOtpSender.<RuntimeException>sneakyThrow(failure);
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

    /** La prochaine autorisation est refusée par la politique d'envoi (comme un numéro hors liste). */
    void refuseNextAuthorization() {
        refuseNext.set(true);
    }

    /** Chiffres des codes dont l'envoi a échoué. */
    List<String> failedCodes() {
        settle();
        return List.copyOf(failedCodes);
    }

    /** Envois terminés, après avoir attendu ceux qui sont en file ou en cours. */
    List<SentCode> sent() {
        settle();
        return List.copyOf(sent);
    }

    /** Envois terminés à cet instant, sans attendre. */
    List<SentCode> sentWithoutWaiting() {
        return List.copyOf(sent);
    }

    /** Noms des fils qui ont appelé {@link #sendLoginCode} (envois commencés, réussis ou non). */
    List<String> sendThreadNames() {
        return List.copyOf(sendThreadNames);
    }

    /** Chiffres du dernier code envoyé. */
    String lastCode() {
        settle();
        if (sent.isEmpty()) {
            throw new IllegalStateException("Aucun code envoyé.");
        }
        return sent.get(sent.size() - 1).digits();
    }

    void clear() {
        settle();
        sent.clear();
        sendThreadNames.clear();
        failedCodes.clear();
        nextFailure.set(null);
        refuseNext.set(false);
        sendDelayMillis = 0;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneakyThrow(Throwable failure) throws T {
        throw (T) failure;
    }
}
