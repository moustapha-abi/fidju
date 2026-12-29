package sn.fidju.ride;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.ActivePassengerLock;
import sn.fidju.shared.IdGenerator;
import sn.fidju.shared.PhoneNumber;

/**
 * Création d'un lien de partage du trajet ({@code createRideShareLink}, L1-RID-04, issue #822).
 *
 * <p>Jeton : 256 bits tirés de {@link SecureRandom}, en base64url (ADR 0015). La table des liens
 * ({@code ride_share_links}) n'en garde que le condensat SHA-256. Une copie en clair, jeton et {@code url}, est dans la
 * réponse mémorisée pour l'idempotence ({@code ride_idempotent_requests}) jusqu'à l'échéance, puis en est retirée
 * ({@link RideShareLinkResponseErasure}, une passe par minute).
 *
 * <p>Échéance : création plus la durée de validité, fixée ici et jamais modifiée. L'arrêt anticipé, après la fin de
 * la course, relève de la lecture ({@code getSharedRide}, pas encore réalisée).
 *
 * <p>Le SMS part pendant la requête (choix 135 A), après l'écriture du lien et avant la validation de la transaction : si
 * la validation échouait ensuite, le proche recevrait un lien sans effet et le passager, une erreur.
 *
 * <p>Ordre des verrous : compte du passager (partagé), liens du passager (consultatif), puis course ({@code FOR UPDATE}).
 * Les annulations et les transitions ne prennent que la course parmi ces trois : aucune attente croisée.
 */
@Service
@EnableConfigurationProperties(RideShareLinkProperties.class)
class RideShareLinkService {

    private static final Logger log = LoggerFactory.getLogger(RideShareLinkService.class);

    private static final int TOKEN_BYTES = 32;

    private static final String LIMITED_DETAIL = "Trop de liens de partage demandés : réessayer plus tard.";

    private final RideRepository rides;
    private final RideShareLinkRepository links;
    private final RideShareLinkSms sms;
    private final RideShareLinkProperties properties;
    private final ActivePassengerLock passengers;
    private final IdGenerator ids;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    RideShareLinkService(
            RideRepository rides,
            RideShareLinkRepository links,
            RideShareLinkSms sms,
            RideShareLinkProperties properties,
            ActivePassengerLock passengers,
            IdGenerator ids,
            Clock clock) {
        this.rides = rides;
        this.links = links;
        this.sms = sms;
        this.properties = properties;
        this.passengers = passengers;
        this.ids = ids;
        this.clock = clock;
        List<String> missing = properties.missing();
        if (!missing.isEmpty()) {
            log.warn(
                    "Partage du trajet fermé : createRideShareLink répond 429 RATE_LIMITED. Propriétés manquantes : {}.",
                    missing);
        }
    }

    /**
     * Crée un lien pour la course du passager et l'envoie par SMS si un numéro est donné.
     *
     * @param recipient numéro du proche, ou {@code null}
     * @throws RideException {@code 404} pour une course inconnue ou d'un autre compte ; {@code 409 RIDE_NOT_ACTIVE} pour
     *     une course {@code TERMINEE}, {@code PAYEE} ou {@code ANNULEE}
     * @throws RideRateLimitedException partage fermé, ou plafond atteint
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = RideException.class)
    public RideShareLink create(UUID passenger, UUID rideId, PhoneNumber recipient) {
        // Suppression du compte en concurrence (L1-ACC-03) : attendue, puis refusée.
        passengers.lockActive(passenger);
        // Une création du même passager à la fois : sans cela, deux requêtes passeraient les plafonds ensemble.
        links.lockPassenger(passengerLockKey(passenger));
        // Lue et verrouillée après cette attente, comme par les annulations et les transitions : le statut contrôlé est
        // celui en base, et la course ne peut plus être close avant la fin de la transaction (lien et SMS compris).
        StoredRide ride = rides.lockById(rideId)
                .filter(found -> passenger.equals(found.passengerId()))
                .orElseThrow(RideException::notFound);
        if (ride.status() == RideStatus.TERMINEE
                || ride.status() == RideStatus.PAYEE
                || ride.status() == RideStatus.ANNULEE) {
            throw new RideException(
                    RideErrorCode.RIDE_NOT_ACTIVE, "La course est finie : son trajet ne peut plus être partagé.");
        }
        if (!properties.missing().isEmpty()) {
            throw new RideRateLimitedException("Le partage du trajet n'est pas encore ouvert.", null);
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        requireUnderLimits(passenger, rideId, now);

        byte[] secret = new byte[TOKEN_BYTES];
        random.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        Instant expiresAt = now.plus(properties.validity());
        links.insert(ids.newId(), rideId, RideIdempotency.sha256(token), now, expiresAt);

        String url = properties.url(token);
        boolean smsSent = recipient != null && sms.send(recipient, url);
        log.info("Lien de partage créé pour la course {} (SMS demandé : {}, parti : {}).",
                rideId, recipient != null, smsSent);
        return new RideShareLink(token, url, expiresAt, smsSent);
    }

    /** Clé du verrou consultatif des créations d'un passager : les 8 premiers octets d'une empreinte propre aux liens. */
    static long passengerLockKey(UUID passenger) {
        return ByteBuffer.wrap(RideIdempotency.sha256("ride-share-link:" + passenger), 0, Long.BYTES)
                .getLong();
    }

    private void requireUnderLimits(UUID passenger, UUID rideId, Instant now) {
        Instant since = now.minus(properties.limitWindow());
        Optional<Instant> ofRide = links.nthRecentOfRide(rideId, properties.maxLinksPerRide(), since);
        Optional<Instant> ofPassenger =
                links.nthRecentOfPassenger(passenger, properties.maxLinksPerPassenger(), since);
        // Les deux plafonds atteints : le délai est celui du dernier à se libérer.
        Optional<Instant> blocking = ofRide.isEmpty()
                ? ofPassenger
                : ofPassenger.filter(other -> other.isAfter(ofRide.get())).or(() -> ofRide);
        if (blocking.isPresent()) {
            Duration wait = Duration.between(now, blocking.get().plus(properties.limitWindow()));
            throw new RideRateLimitedException(LIMITED_DETAIL, Math.max(1, (wait.toMillis() + 999) / 1000));
        }
    }
}
