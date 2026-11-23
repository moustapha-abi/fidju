package sn.fidju.notification;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Échange HTTP borné de bout en bout : une seule échéance couvre la connexion, l'envoi, les en-têtes <em>et</em> la
 * réception complète du corps. Le délai d'une {@link HttpRequest} ne couvre que l'arrivée des en-têtes ; un serveur qui
 * envoie ses en-têtes puis bloque le corps garderait sinon le fil (et, chez l'écouteur, sa transaction et sa connexion
 * à la base) sans limite. À l'échéance, l'échange est annulé. Le corps gardé est limité à {@code maxBytes} ; le reste est
 * lu et jeté, toujours sous la même échéance.
 *
 * <p>Messages d'exception fixes : ni l'adresse, ni un fragment de réponse.
 */
final class BoundedHttp {

    /** Statut et corps (tronqué à la limite, UTF-8). */
    record Response(int status, String body) {}

    private BoundedHttp() {}

    static Response exchange(HttpClient client, HttpRequest request, int maxBytes, Duration deadline)
            throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<byte[]>> future = client.sendAsync(
                request, info -> HttpResponse.BodySubscribers.fromSubscriber(new Limited(maxBytes), Limited::bytes));
        try {
            HttpResponse<byte[]> response = future.get(deadline.toMillis(), TimeUnit.MILLISECONDS);
            return new Response(response.statusCode(), new String(response.body(), StandardCharsets.UTF_8));
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new HttpTimeoutException("Échéance de l'échange dépassée.");
        } catch (ExecutionException e) {
            future.cancel(true);
            throw new IOException("Échange impossible.");
        } catch (InterruptedException e) {
            future.cancel(true);
            throw e;
        }
    }

    /** Garde au plus {@code max} octets du corps, lit et jette le reste. */
    private static final class Limited implements Flow.Subscriber<List<ByteBuffer>> {

        private final byte[] buffer;
        private int size;

        Limited(int max) {
            this.buffer = new byte[max];
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> items) {
            for (ByteBuffer item : items) {
                int n = Math.min(item.remaining(), buffer.length - size);
                item.get(buffer, size, n);
                size += n;
            }
        }

        @Override
        public void onError(Throwable throwable) {
            // L'erreur est rendue par le futur de l'échange.
        }

        @Override
        public void onComplete() {
            // Rien : le corps est rendu par bytes().
        }

        byte[] bytes() {
            return java.util.Arrays.copyOf(buffer, size);
        }
    }
}
