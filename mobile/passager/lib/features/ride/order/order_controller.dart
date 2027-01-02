import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/api_providers.dart';
import '../../share/share_controller.dart';
import '../departure/departure_state.dart';
import '../destination/destination_providers.dart';
import '../destination/landmark.dart';
import '../price/price_api.dart';
import '../price/price_estimate.dart';
import '../price/price_providers.dart';
import '../price/promo_controller.dart';
import 'order_models.dart';
import 'ride_api.dart';

/// Appel `createPassengerRide`, avec le jeton du passager.
final Provider<RideApi> rideApiProvider = Provider<RideApi>(
  (Ref ref) => RideApi(
    ref.watch(apiClientProvider),
    runner: ref.watch(sessionRequestRunnerProvider),
  ),
);

/// Estimation demandée **avec** le jeton du passager au moment de commander :
/// seule une telle estimation est reprise par `createPassengerRide` (celle que
/// l'écran affiche avant la connexion est anonyme et n'est pas enregistrée).
final Provider<PriceApi> orderPriceApiProvider = Provider<PriceApi>(
  (Ref ref) => PriceApi(
    ref.watch(apiClientProvider),
    runner: ref.watch(sessionRequestRunnerProvider),
  ),
);

/// Générateur des clés d'idempotence, remplaçable en test.
final Provider<String Function()> orderKeyGeneratorProvider = Provider<String Function()>(
  (Ref ref) => IdempotencyKey.generate,
);

/// Générateur des clés de l'estimation avec jeton, remplaçable en test. Le cœur
/// exige une `Idempotency-Key` à cet appel ; elle est propre à l'estimation,
/// distincte de celle de la course.
final Provider<String Function()> estimateKeyGeneratorProvider = Provider<String Function()>(
  (Ref ref) => IdempotencyKey.generate,
);

/// Où en est la commande.
enum OrderPhase {
  /// Rien n'est en cours.
  idle,

  /// « Commander » a été touché sans session : la connexion est ouverte, et la
  /// commande part dès que la session est ouverte.
  awaitingLogin,

  /// Envoi en cours : le bouton est occupé, un second appui ne fait rien.
  sending,

  /// Échec : [OrderState.failure] dit pourquoi.
  failed,

  /// Course créée : [OrderState.ride].
  placed,
}

/// État de la commande, tenu en mémoire seulement.
class OrderState {
  /// Crée un état.
  const OrderState({this.phase = OrderPhase.idle, this.failure, this.ride});

  /// Phase.
  final OrderPhase phase;

  /// Cause de l'échec, quand [phase] vaut [OrderPhase.failed].
  final OrderFailureKind? failure;

  /// Course créée, quand [phase] vaut [OrderPhase.placed].
  final PlacedRide? ride;
}

/// Une tentative de commande : sa clé d'idempotence, générée une seule fois, et
/// l'estimation qu'elle a obtenue. Tant qu'aucune réponse définitive n'est
/// reçue, chaque renvoi de la même commande les réutilise.
class _Attempt {
  _Attempt({required this.key, required this.trip});

  final String key;
  final _Trip trip;

  /// Estimation demandée avec le jeton, gardée pour que le corps de la requête
  /// reste identique au renvoi (sinon le cœur refuse la clé : `IDEMPOTENCY_KEY_REUSED`).
  PriceEstimate? estimate;

  /// Clé de l'estimation avec jeton, générée au premier appel et reprise à chaque
  /// renvoi tant que l'estimation n'est pas obtenue.
  String? estimateKey;
}

/// Lecture de la course ouverte en cours (voir [OrderController.recoverOpenRide]).
typedef _Recovery = ({int epoch, Future<bool> reading});

/// Le trajet, le mode choisi et le code promotionnel appliqué : deux commandes qui diffèrent d'un seul champ
/// n'ont pas la même clé.
typedef _Trip = ({
  GeoPoint pickup,
  DestinationSelection destination,
  PassengerPaymentMethod method,
  String? promoCode,
});

/// Envoi de la commande depuis l'écran « Prix et paiement ».
///
/// - La connexion n'est demandée qu'à « Commander » (ADR 0061, décision 3) ; la
///   commande part d'elle-même dès que la session est ouverte, sans ressaisie.
/// - Une `Idempotency-Key` par tentative, réutilisée à chaque renvoi tant que
///   le cœur n'a pas répondu définitivement : jamais deux courses.
/// - Aucune file locale dans cette partie : sans réseau, la commande n'est pas
///   gardée, le passager la renvoie lui-même.
class OrderController extends Notifier<OrderState> {
  _Attempt? _attempt;

  /// Lecture de la course ouverte en cours, avec l'époque de la session qui l'a lancée.
  _Recovery? _recovery;

  /// Compte qui a lancé la tentative en cours (`null` : commande demandée sans session).
  /// La commande en attente n'est jamais envoyée sous un autre compte.
  String? _orderUser;

  /// La commande attend la connexion parce que la session a pris fin pendant l'envoi (et non
  /// parce que le passager n'avait pas de session) : abandonnée, elle redit pourquoi.
  bool _endedMidOrder = false;

  /// L'écran de connexion a été fermé pendant l'envoi : la fin de session qui suit ne laisse
  /// pas une commande en attente sans écran.
  bool _loginClosedWhileSending = false;

  @override
  OrderState build() {
    ref.listen(sessionControllerProvider, (
      AsyncValue<SessionState>? previous,
      AsyncValue<SessionState> next,
    ) {
      final SessionState? session = next.value;
      // Une session ouverte après la commande en attente (connexion), jamais un simple
      // renouvellement de la session déjà ouverte.
      if (state.phase == OrderPhase.awaitingLogin &&
          session is SessionSignedIn &&
          previous?.value is! SessionSignedIn) {
        unawaited(resume());
      }
      // Session fermée : la course suivie est celle d'un compte qui n'est plus
      // connecté, elle n'est plus gardée (donnée personnelle).
      if (session != null && session is! SessionSignedIn) _discardRide();
    });
    return const OrderState();
  }

  _Trip? _currentTrip() {
    final GeoPoint? pickup = ref.read(departurePointProvider);
    final DestinationSelection? destination = ref.read(destinationSelectionProvider);
    final PassengerPaymentMethod? method = ref.read(paymentChoiceProvider);
    if (pickup == null || destination == null || method == null) return null;
    return (
      pickup: pickup,
      destination: destination,
      method: method,
      promoCode: ref.read(promoProvider).codeFor(_currentUserId()),
    );
  }

  /// Commande la course. [signedIn] dit si une session est ouverte : sinon, la
  /// tentative est préparée (sa clé est déjà fixée) et la commande attend la
  /// connexion.
  Future<void> order({required bool signedIn}) async {
    if (state.phase == OrderPhase.sending || ref.read(promoProvider).verifying) return;
    // La tentative d'un autre compte n'est jamais reprise : clé et estimation neuves.
    if (_isForeign) _forgetAttempt();
    final _Trip? trip = _currentTrip();
    if (trip == null) return;
    final _Attempt? known = _attempt;
    final _Attempt attempt = known != null && known.trip == trip
        ? known
        : _Attempt(key: ref.read(orderKeyGeneratorProvider)(), trip: trip);
    if (!signedIn && !identical(attempt, known)) _orderUser = null;
    _attempt = attempt;
    if (!signedIn) {
      state = const OrderState(phase: OrderPhase.awaitingLogin);
      return;
    }
    _orderUser = _currentUserId();
    _endedMidOrder = false;
    _loginClosedWhileSending = false;
    await _send(attempt);
  }

  String? _currentUserId() {
    final SessionState? session = ref.read(sessionControllerProvider).value;
    return session is SessionSignedIn ? session.userId : null;
  }

  /// Règle unique : la tentative appartient au compte qui l'a lancée (`_orderUser`). Vrai si
  /// un autre compte est connecté.
  bool get _isForeign {
    final String? owner = _orderUser;
    final String? current = _currentUserId();
    return owner != null && current != null && owner != current;
  }

  /// Oublie la tentative et ce qui s'y rattache (l'état affiché n'est pas touché).
  void _forgetAttempt() {
    _attempt = null;
    _orderUser = null;
    _endedMidOrder = false;
    _loginClosedWhileSending = false;
  }

  /// Le passager a fermé l'écran de connexion sans se connecter : la commande en attente
  /// est abandonnée (une connexion ultérieure, sans rapport, ne la lance pas) mais sa
  /// tentative est gardée, donc « Commander » repart avec la même clé. Sans effet si une
  /// session est ouverte. Quand la commande attendait à cause d'une fin de session, le
  /// message de fin de session et « Se connecter » reviennent.
  void abandonLogin() {
    if (!ref.mounted || _currentUserId() != null) return;
    if (state.phase == OrderPhase.sending) {
      // Requête en vol : la fin de session qui suit ne doit pas attendre un écran fermé.
      _loginClosedWhileSending = true;
      return;
    }
    if (state.phase != OrderPhase.awaitingLogin) return;
    state = _endedMidOrder
        ? const OrderState(phase: OrderPhase.failed, failure: OrderFailureKind.sessionExpired)
        : const OrderState();
  }

  /// La session a pris fin pendant l'envoi : la commande attend la reconnexion, avec sa
  /// tentative (même clé : le cœur rend la course déjà créée s'il y en a une, et n'a rien
  /// créé après un `401` définitif). Faux si une session est ouverte (autre compte) : la
  /// tentative n'est alors pas reprise.
  bool _awaitReconnection() {
    final SessionState? session = ref.read(sessionControllerProvider).value;
    if (session == null || session is SessionSignedIn) return false;
    if (session is SessionExpired && session.reason == SessionEndReason.accountDisabled) {
      // Compte désactivé : se reconnecter n'y changerait rien.
      _forgetAttempt();
      state = const OrderState(phase: OrderPhase.failed, failure: OrderFailureKind.accountDisabled);
      return true;
    }
    final bool loginClosed = _loginClosedWhileSending;
    _loginClosedWhileSending = false;
    _endedMidOrder = true;
    state = loginClosed
        ? const OrderState(phase: OrderPhase.failed, failure: OrderFailureKind.sessionExpired)
        : const OrderState(phase: OrderPhase.awaitingLogin);
    return true;
  }

  /// Une course créée ou retrouvée n'est gardée que pour le compte qui l'a commandée : session
  /// fermée, la commande attend la reconnexion (même clé, le cœur rend la même course) ; autre
  /// compte, la tentative est oubliée. Vrai si la course n'est pas gardée.
  bool _dropRideOfAnotherSession() {
    if (_isForeign) {
      _forgetAttempt();
      state = const OrderState();
      return true;
    }
    if (_orderUser != null && _currentUserId() == null) return _awaitReconnection();
    return false;
  }

  /// Reprend la commande en attente de connexion, session ouverte.
  Future<void> resume() async {
    if (state.phase != OrderPhase.awaitingLogin) return;
    if (_isForeign) {
      // Autre compte : la commande de l'ancien n'est pas envoyée sous celui-ci.
      _forgetAttempt();
      state = const OrderState();
      return;
    }
    final String? code = _attempt?.trip.promoCode;
    if (code != null && code != ref.read(promoProvider).codeFor(_currentUserId())) {
      // La réduction préparée n'est pas celle de ce compte : rien n'est commandé
      // d'office à un autre montant que celui qui était affiché.
      _forgetAttempt();
      ref.read(promoProvider.notifier).reset();
      state = const OrderState();
      return;
    }
    await order(signedIn: true);
  }

  /// Efface l'échec affiché (le passager recalcule le prix ou change de trajet).
  void clearFailure() {
    if (state.phase == OrderPhase.failed) state = const OrderState();
  }

  /// Au lancement : retrouve la course à reprendre du passager (`listRides`,
  /// statuts de [RideApi.resumableStatuses]) et la met en suivi. Vrai si une course a été retrouvée. Sans réseau ou en cas
  /// d'erreur, rien ne change : l'accueil reste utilisable. Ne fait rien si une
  /// commande est déjà en cours.
  ///
  /// Une lecture déjà en cours pour la même session est partagée : au retour d'une
  /// session, le lancement (`rideRecoveryProvider`) et le suivi (`reopenOpenRide`) la
  /// demandent ensemble, et une seule lecture part. Une lecture commencée sous une autre
  /// session n'est pas partagée (son résultat serait écarté).
  Future<bool> recoverOpenRide() async {
    if (state.phase != OrderPhase.idle) return false;
    final int epoch = ref.read(sessionControllerProvider.notifier).sessionEpoch;
    final _Recovery? running = _recovery;
    if (running != null && running.epoch == epoch) return running.reading;
    // Posée avant tout `await` : l'appel suivant trouve la lecture en cours.
    late final Future<bool> reading;
    reading = _readOpenRide().whenComplete(() {
      if (identical(_recovery?.reading, reading)) _recovery = null;
    });
    _recovery = (epoch: epoch, reading: reading);
    return reading;
  }

  Future<bool> _readOpenRide() async {
    final PlacedRide? ride = await _findOpenRide();
    if (!ref.mounted || ride == null || state.phase != OrderPhase.idle) return false;
    state = OrderState(phase: OrderPhase.placed, ride: ride);
    return true;
  }

  /// Oublie la course suivie, sans toucher à une commande en attente de connexion.
  void _discardRide() {
    if (state.ride != null) state = const OrderState();
  }

  /// Après une reconnexion ou un changement de compte : écarte la course de
  /// l'ancienne session (sans effet sur une commande en cours) puis retrouve la
  /// course ouverte du compte connecté. Vrai si une course a été retrouvée.
  Future<bool> reopenOpenRide() async {
    if (state.ride != null) state = const OrderState();
    return recoverOpenRide();
  }

  /// Lit la course à reprendre ; toute erreur donne `null` (aucune course reprise).
  /// L'époque de la session est relevée avant l'appel : si elle a changé au
  /// retour (déconnexion, autre compte), la course lue n'est pas reprise.
  Future<PlacedRide?> _findOpenRide() async {
    final int epoch = ref.read(sessionControllerProvider.notifier).sessionEpoch;
    try {
      final PlacedRide? ride = await ref.read(rideApiProvider).findOpenRide();
      return ref.read(sessionControllerProvider.notifier).sessionEpoch == epoch ? ride : null;
    } on Object {
      return null;
    }
  }

  /// « Payer cette course » sur l'accueil (ADR 0071, décision 1), ou course en cours
  /// ou non payée ouverte depuis « Mes courses » : met la course en suivi. Faux, sans
  /// effet, pendant l'envoi d'une commande.
  bool showUnpaidRide(PlacedRide ride) {
    if (state.phase == OrderPhase.sending) return false;
    _forgetAttempt();
    state = OrderState(phase: OrderPhase.placed, ride: ride);
    return true;
  }

  /// Quitte le suivi : la prochaine commande repart de zéro.
  void finish() {
    if (ref.exists(shareControllerProvider)) ref.read(shareControllerProvider.notifier).clear();
    _forgetAttempt();
    state = const OrderState();
  }

  Future<void> _send(_Attempt attempt) async {
    // Occupé avant tout `await` : un second appui trouve l'envoi déjà en cours.
    state = const OrderState(phase: OrderPhase.sending);
    try {
      PriceEstimate? estimate = attempt.estimate;
      if (estimate == null) {
        estimate = await _estimate(attempt);
        final bool discounted = attempt.trip.promoCode != null;
        if (discounted && estimate.discountXof <= 0) {
          throw const OrderFailure(OrderFailureKind.promoRefused);
        }
        final int? shown = discounted
            ? ref.read(promoProvider).applied?.amountDueXof
            : ref.read(priceEstimateProvider).value?.amountDueXof;
        if (shown != null && shown != estimate.amountDueXof) {
          if (discounted) ref.read(promoProvider.notifier).updateApplied(estimate);
          // Le prix a changé depuis l'affichage : rien n'est envoyé, le passager le revoit.
          ref.invalidate(priceEstimateProvider);
          throw const OrderFailure(OrderFailureKind.priceChanged);
        }
        attempt.estimate = estimate;
      }
      final String? estimateId = estimate.id;
      if (estimateId == null) throw const OrderFailure(OrderFailureKind.failed);
      final PlacedRide ride = await ref
          .read(rideApiProvider)
          .createPassengerRide(
            idempotencyKey: attempt.key,
            priceEstimateId: estimateId,
            pickup: attempt.trip.pickup,
            destination: attempt.trip.destination,
            paymentMethod: attempt.trip.method,
          );
      if (!ref.mounted) return;
      if (_dropRideOfAnotherSession()) return;
      _attempt = null;
      _orderUser = null;
      // Le mode et le code sont remis à zéro : la course suivante ne repart pas avec eux.
      ref.read(paymentChoiceProvider.notifier).reset();
      ref.read(promoProvider.notifier).reset();
      state = OrderState(phase: OrderPhase.placed, ride: ride);
    } on OrderFailure catch (failure) {
      if (!ref.mounted) return;
      // Session terminée pendant l'envoi (`401` définitif, session déjà fermée) : la commande
      // attend la reconnexion et repart seule, avec la même tentative.
      if (failure.kind == OrderFailureKind.sessionExpired && _awaitReconnection()) return;
      // Réponse définitive : la tentative est close, la suivante aura une nouvelle clé.
      if (!failure.keepsKey) _attempt = null;
      // Code refusé à la commande : plus aucune réduction affichée.
      if (failure.kind == OrderFailureKind.promoRefused ||
          failure.kind == OrderFailureKind.promoTooManyAttempts) {
        ref.read(promoProvider.notifier).reset();
      }
      if (failure.kind == OrderFailureKind.rideAlreadyOpen) {
        // `409 PASSENGER_RIDE_ALREADY_OPEN` : la course existe déjà, on la rejoint
        // au lieu d'un message sans issue. Si elle n'est pas retrouvée (réseau,
        // erreur de lecture, statut que le suivi ne décrit pas), le message reste
        // affiché.
        final PlacedRide? existing = await _findOpenRide();
        if (!ref.mounted) return;
        if (existing != null) {
          if (_dropRideOfAnotherSession()) return;
          ref.read(paymentChoiceProvider.notifier).reset();
          ref.read(promoProvider.notifier).reset();
          state = OrderState(phase: OrderPhase.placed, ride: existing);
          return;
        }
      }
      state = OrderState(phase: OrderPhase.failed, failure: failure.kind);
    } on SessionChanged {
      // La session a changé pendant l'envoi : on ne rejoue pas sous un autre compte. Fermée
      // sans autre compte connecté, la commande attend la reconnexion du même compte.
      if (!ref.mounted) return;
      if (_awaitReconnection()) return;
      _attempt = null;
      state = const OrderState(phase: OrderPhase.failed, failure: OrderFailureKind.sessionExpired);
    } on Object {
      // Cause imprévue : le bouton ne reste jamais occupé. La tentative est gardée,
      // le renvoi reprend la même clé (le cœur rend la course déjà créée, s'il y en a une).
      if (!ref.mounted) return;
      state = const OrderState(phase: OrderPhase.failed, failure: OrderFailureKind.failed);
    }
  }

  Future<PriceEstimate> _estimate(_Attempt attempt) async {
    final _Trip trip = attempt.trip;
    final String key = attempt.estimateKey ??= ref.read(estimateKeyGeneratorProvider)();
    try {
      return await ref
          .read(orderPriceApiProvider)
          .estimate(
            PriceRequest(
              pickup: trip.pickup,
              dropoff: trip.destination.point,
              promoCode: trip.promoCode,
            ),
            authenticated: true,
            idempotencyKey: key,
          );
    } on PriceFailure catch (failure) {
      throw OrderFailure(switch (failure.kind) {
        PriceFailureKind.offline => OrderFailureKind.offline,
        PriceFailureKind.outsideZone => OrderFailureKind.outsideZone,
        PriceFailureKind.rateLimited => OrderFailureKind.busy,
        PriceFailureKind.unauthorized => OrderFailureKind.sessionExpired,
        PriceFailureKind.accountDisabled => OrderFailureKind.accountDisabled,
        PriceFailureKind.failed => OrderFailureKind.failed,
        PriceFailureKind.promoInvalid ||
        PriceFailureKind.promoExhausted ||
        PriceFailureKind.promoPassengerLimit => OrderFailureKind.promoRefused,
        PriceFailureKind.promoTooManyAttempts => OrderFailureKind.promoTooManyAttempts,
      });
    }
  }
}

/// Commande en cours ou terminée.
final NotifierProvider<OrderController, OrderState> orderProvider =
    NotifierProvider<OrderController, OrderState>(OrderController.new);
