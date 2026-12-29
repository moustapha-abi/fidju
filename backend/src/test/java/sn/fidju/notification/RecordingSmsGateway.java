package sn.fidju.notification;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import sn.fidju.account.LoginCode;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Passerelle SMS de test, publique pour que les tests des autres modules (par exemple l'escalade des alertes de sécurité,
 * {@code sn.fidju.safety}) puissent l'importer alors que {@link SmsGateway} reste en visibilité package. Elle garde en
 * mémoire les SMS d'escalade « envoyés », peut échouer pour certains numéros et bloquer le premier envoi pour éprouver
 * deux passes concurrentes. À utiliser avec un fournisseur de test ({@code fidju.notification.sms.provider} autre que
 * {@code fake}), pour que le faux fournisseur de production ne soit pas créé.
 *
 * <p><strong>Données de test fictives</strong> : numéros inventés ; {@link Sent#toString()} ne montre rien.
 */
public final class RecordingSmsGateway implements SmsGateway {

    /** SMS d'escalade ou de reçu remis à la passerelle. */
    public record Sent(String recipient, String text) {

        @Override
        public String toString() {
            return "Sent[masqué]";
        }
    }

    private final List<Sent> sent = new CopyOnWriteArrayList<>();
    private final Set<String> failing = ConcurrentHashMap.newKeySet();
    /** Porte du blocage : reste en place après l'entrée de l'envoi bloqué, pour que {@link #releaseBlockedSend()} l'ouvre. */
    private volatile CountDownLatch release;
    /** Vrai tant que le blocage armé n'a pas été pris par un envoi : seul le premier envoi s'y arrête. */
    private final AtomicBoolean armed = new AtomicBoolean();
    private volatile CountDownLatch entered = new CountDownLatch(1);

    private final List<Sent> shareLinks = new CopyOnWriteArrayList<>();

    /** SMS de partage du trajet remis, dans l'ordre. */
    public List<Sent> shareLinks() {
        return List.copyOf(shareLinks);
    }

    @Override
    public void sendRideShareLink(PhoneNumber recipient, String text) {
        if (failing.contains(recipient.value())) {
            throw new SmsDeliveryException();
        }
        shareLinks.add(new Sent(recipient.value(), text));
    }

    /** SMS d'escalade remis, dans l'ordre. */
    public List<Sent> sent() {
        return List.copyOf(sent);
    }

    /** Vide les envois, les échecs programmés et l'éventuel blocage. */
    public void reset() {
        sent.clear();
        shareLinks.clear();
        failing.clear();
        armed.set(false);
        releaseBlockedSend();
        release = null;
        entered = new CountDownLatch(1);
    }

    /** Les envois à ce numéro échouent ({@link SmsDeliveryException}) jusqu'à {@link #reset()} ou {@link #stopFailing()}. */
    public void failFor(String number) {
        failing.add(number);
    }

    /** Plus aucun échec programmé. */
    public void stopFailing() {
        failing.clear();
    }

    /**
     * Le prochain envoi d'escalade attend {@link #releaseBlockedSend()} ; {@link #awaitBlockedSend} dit quand il y est.
     */
    public void blockNextSend() {
        entered = new CountDownLatch(1);
        release = new CountDownLatch(1);
        armed.set(true);
    }

    /** Vrai quand l'envoi bloqué est en cours dans la passerelle (dans le délai donné). */
    public boolean awaitBlockedSend(long seconds) throws InterruptedException {
        return entered.await(seconds, TimeUnit.SECONDS);
    }

    /** Libère l'envoi bloqué. */
    public void releaseBlockedSend() {
        CountDownLatch gate = release;
        if (gate != null) {
            gate.countDown();
        }
    }

    @Override
    public void sendLoginCode(PhoneNumber recipient, LoginCode code, Language language) {
        // Pas de code de connexion dans ces tests.
    }

    @Override
    public void sendRideStep(PhoneNumber recipient, String text) {
        // Pas de SMS de course dans ces tests.
    }

    @Override
    public void sendReceipt(PhoneNumber recipient, String text) {
        if (failing.contains(recipient.value())) {
            throw new SmsDeliveryException();
        }
        sent.add(new Sent(recipient.value(), text));
    }

    @Override
    public void sendSafetyEscalation(PhoneNumber recipient, String text) {
        CountDownLatch gate = release;
        if (gate != null && armed.compareAndSet(true, false)) {
            // Seul le premier envoi attend : les suivants passent. La porte reste référencée pour être ouverte.
            entered.countDown();
            try {
                if (!gate.await(30, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Envoi bloqué jamais libéré.");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Envoi interrompu.");
            }
        }
        if (failing.contains(recipient.value())) {
            throw new SmsDeliveryException();
        }
        sent.add(new Sent(recipient.value(), text));
    }

    /** Déclare la passerelle de test comme passerelle principale du contexte. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {

        @Bean
        @Primary
        RecordingSmsGateway recordingSmsGateway() {
            return new RecordingSmsGateway();
        }
    }
}
