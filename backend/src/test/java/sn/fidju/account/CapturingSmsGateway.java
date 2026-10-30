package sn.fidju.account;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import sn.fidju.notification.LoginCode;
import sn.fidju.notification.SmsGateway;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/** Faux fournisseur de test : garde en mémoire les codes « envoyés », pour que le test les saisisse. */
final class CapturingSmsGateway implements SmsGateway {

    record SentCode(PhoneNumber recipient, String digits, Language language) {

        @Override
        public String toString() {
            return "SentCode[" + recipient + "]";
        }
    }

    private final List<SentCode> sent = new CopyOnWriteArrayList<>();

    @Override
    public void sendLoginCode(PhoneNumber recipient, LoginCode code, Language language) {
        sent.add(new SentCode(recipient, code.digits(), language));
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
    }
}
