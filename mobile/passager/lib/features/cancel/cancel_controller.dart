import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:riverpod_annotation/riverpod_annotation.dart';

import '../ride/tracking/ride_tracking.dart';
import '../ride/tracking/tracked_ride.dart';
import 'cancel_gateway.dart';
import 'cancel_models.dart';
import 'cancel_state.dart';

part 'cancel_controller.g.dart';

/// La course ne peut plus être annulée par un geste de ce parcours : terminée, payée ou
/// annulée. C'est « la fin de la course » qui lève une annulation non confirmée (ADR 0084).
bool cancelRideEnded(TrackedRide ride) =>
    ride.isClosed || ride.stage == TrackingStage.completed;

/// Annulation envoyée dont la réponse n'est pas arrivée : de quoi la renvoyer à
/// l'identique. Gardé en mémoire seulement, jamais persisté.
class _Doubt {
  const _Doubt({
    required this.rideId,
    required this.userId,
    required this.key,
    required this.reason,
    required this.label,
    required this.cause,
  });

  final String rideId;

  /// Compte qui a envoyé la demande : une autre session ne la reprend jamais.
  final String? userId;
  final String key;
  final CancelReason reason;
  final String label;
  final CancelDoubtCause cause;

  _Doubt withCause(CancelDoubtCause cause) => _Doubt(
    rideId: rideId,
    userId: userId,
    key: key,
    reason: reason,
    label: label,
    cause: cause,
  );
}

/// Annulation de la demande ou de la course par le passager (L1-RID-04, issue #652,
/// partie 1 ; maquette : proposition 59 du design ; règle : ADR 0084).
///
/// Règles :
/// - l'annulation est offerte avant la prise en charge (`DEMANDEE` à `SUR_PLACE`), jamais
///   en `EN_COURSE` : c'est l'écran de suivi qui décide des portes d'entrée ;
/// - la raison est l'un des cinq libellés à toucher ; ce libellé est le motif envoyé ;
/// - le corps de la demande ne porte que `reason` : jamais de position ;
/// - la demande part en appel direct, jamais en file locale : sans réseau,
///   « Confirmer l'annulation » est inactif et rien n'est gardé ([CancelState.canConfirm]
///   est le seul endroit de cette règle) ;
/// - « annulée » n'est affiché que sur la réponse `200` du cœur ;
/// - **doute gardé** : une demande partie sans réponse laisse « Annulation non confirmée ».
///   La même clé d'idempotence et la même raison servent à chaque renvoi, jusqu'à une
///   relecture RÉUSSIE de la course (« Retour au suivi » avec du réseau), une réponse
///   `200` ou la fin de la course. Un refus reçu au renvoi (`401` surtout) ne lève
///   rien : il ne dit pas que le premier envoi n'est pas parti ;
/// - le doute est propre à une course et au compte connecté : il survit à une session
///   expirée du même compte (le `401` d'un renvoi la termine), pas à une déconnexion
///   volontaire ni à un autre compte ;
/// - la raison est une donnée du passager : elle reste dans cet état, n'est écrite dans
///   aucun journal ni aucune exception, et n'est jamais persistée ; aucune clé,
///   identifiant ni raison ne passe par une route.
@Riverpod(keepAlive: true)
class CancelController extends _$CancelController {
  /// Annulation non confirmée gardée ; `null` sans doute.
  _Doubt? _doubt;

  /// Compte connecté connu : un autre compte vide tout.
  String? _userId;

  /// Vrai de l'ouverture de l'écran à sa fermeture ([open], [leave]).
  bool _active = false;

  StreamSubscription<bool>? _network;

  /// Dernier état du réseau reçu pendant un envoi (`true` : sans réseau). L'état affiché
  /// ne bouge pas pendant l'appel ; ce dernier état est appliqué à sa fin.
  bool? _offlineDuringSend;

  /// Avance à chaque `build()` et à chaque purge : une réponse partie avant est ignorée.
  int _generation = 0;

  /// Jeton de l'ouverture en cours : une ouverture neuve ou une purge l'avance. Un écran
  /// ne quitte le parcours qu'avec le jeton de SON ouverture ([leave]) : la fermeture
  /// tardive d'un ancien écran ne ferme pas la nouvelle ouverture.
  int _token = 0;

  @override
  CancelState build() {
    ref.onDispose(() => unawaited(_network?.cancel()));
    // `build()` peut être rejoué sur la MÊME instance (fournisseur invalidé) : les champs
    // privés survivent, donc le doute d'un essai ne doit pas servir au suivant.
    _generation++;
    _token++;
    _doubt = null;
    _active = false;
    _network = null;
    _offlineDuringSend = null;
    ref.listen(sessionControllerProvider, (
      AsyncValue<SessionState>? previous,
      AsyncValue<SessionState> next,
    ) {
      final SessionState? session = next.value;
      if (session != null) _onSession(session);
    });
    // Fin de la course : le doute n'a plus d'objet (« fin de la course », ADR 0084).
    ref.listen(rideTrackingProvider, (TrackingState? previous, TrackingState next) {
      final TrackedRide? ride = next.ride;
      final _Doubt? doubt = _doubt;
      if (ride != null && cancelRideEnded(ride) && doubt != null && doubt.rideId == ride.id) {
        _doubt = null;
      }
    });
    final SessionState? current = ref.read(sessionControllerProvider).value;
    _userId = current is SessionSignedIn ? current.userId : null;
    return const CancelState();
  }

  /// Compte connecté : un autre compte, ou une déconnexion volontaire, vide tout.
  void _onSession(SessionState session) {
    if (session is SessionSignedIn) {
      final bool switched = _userId != null && _userId != session.userId;
      _userId = session.userId;
      if (switched) _purge();
      return;
    }
    // Session expirée (le `401` d'un renvoi la termine) : le doute du même compte est
    // gardé, l'identité aussi, pour reconnaître un autre compte à la reconnexion.
    if (session is SessionExpired) return;
    // Déconnexion volontaire : rien de l'ancien compte ne reste.
    _userId = null;
    _purge();
  }

  /// Relit le compte connecté. L'écoute de la session est mise en pause quand personne
  /// n'écoute ce contrôleur (écran fermé) : un changement de compte passé alors n'a pas été
  /// vu. À appeler à l'ouverture et avant chaque envoi.
  void _syncAccount() {
    final SessionState? session = ref.read(sessionControllerProvider).value;
    if (session != null) _onSession(session);
  }

  /// Oublie tout : doute, clé, raison, écoute du réseau. Une réponse d'envoi encore
  /// attendue est écartée (génération). L'écran ouvert se ferme en voyant la course
  /// disparaître de l'état.
  void _purge() {
    _generation++;
    _token++;
    _doubt = null;
    _active = false;
    _offlineDuringSend = null;
    unawaited(_network?.cancel());
    _network = null;
    state = const CancelState();
  }

  CancelGateway get _gateway => ref.read(cancelGatewayProvider);

  /// L'écran d'annulation est ouvert ([open] sans [leave] depuis).
  bool get isOpen => _active;

  /// Jeton de l'ouverture en cours, à rendre à [leave] par l'écran qui la montre.
  int get token => _token;

  /// Ouvre l'écran d'annulation de la course [rideId]. Une annulation non confirmée de la
  /// MÊME course, du même compte, est reprise telle quelle (même raison, même clé) ;
  /// sinon l'écran s'ouvre à neuf, raison vide.
  void open(String rideId) {
    _syncAccount();
    if (_active && state.rideId == rideId && state.phase == CancelPhase.sending) return;
    _token++;
    final _Doubt? doubt = _doubt;
    final bool keep = doubt != null && doubt.rideId == rideId && doubt.userId == _userId;
    if (!keep) _doubt = null;
    _active = true;
    _offlineDuringSend = null;
    state = CancelState(
      rideId: rideId,
      reason: keep ? doubt.reason : null,
      reasonLabel: keep ? doubt.label : null,
      doubt: keep ? doubt.cause : null,
    );
    unawaited(_network?.cancel());
    _network = null;
    try {
      _network = ref
          .read(networkStatusProvider)
          .onlineChanges
          .listen(_onNetwork, onError: (Object _) {});
    } on Object {
      // Flux illisible : on ne bloque pas le passager.
    }
    unawaited(_syncNetwork());
  }

  /// Touche une raison. [label] est son libellé français, envoyé tel quel comme motif.
  /// Sans effet pendant l'envoi ni quand une annulation non confirmée la verrouille.
  void choose(CancelReason reason, String label) {
    if (!state.canChoose || label.trim().isEmpty) return;
    state = state.copyWith(reason: reason, reasonLabel: label);
  }

  void _onNetwork(bool online) {
    if (!ref.mounted) return;
    _setOffline(!online);
  }

  Future<void> _syncNetwork() async {
    bool online;
    try {
      online = await ref.read(networkStatusProvider).isOnline;
    } on Object {
      // État du réseau illisible : on ne bloque pas le passager.
      online = true;
    }
    if (!ref.mounted) return;
    _setOffline(!online);
  }

  void _setOffline(bool offline) {
    if (!_active || state.rideId == null) return;
    // Pendant l'envoi, l'état affiché ne change pas, mais le dernier état du réseau est
    // retenu : il s'applique à la fin de l'appel (voir [_endSend]).
    if (state.phase == CancelPhase.sending) {
      _offlineDuringSend = offline;
      return;
    }
    if (state.offline == offline || state.phase == CancelPhase.done) return;
    state = state.copyWith(offline: offline);
  }

  /// Fin de l'appel : l'état du réseau le plus récent, reçu pendant l'envoi ou, à
  /// défaut, celui déjà affiché.
  bool _endSend() {
    final bool offline = _offlineDuringSend ?? state.offline;
    _offlineDuringSend = null;
    return offline;
  }

  /// « Confirmer l'annulation », ou « Réessayer l'envoi » quand une annulation reste non
  /// confirmée (même clé, même raison). Sans effet sans raison, sans réseau, ou si un
  /// envoi est en cours ([CancelState.canConfirm]).
  Future<void> confirm() async {
    // Un autre compte s'est peut-être connecté sans que l'écoute l'ait vu : rien ne part
    // sous la clé d'un autre compte.
    _syncAccount();
    if (!state.canConfirm) return;
    final String rideId = state.rideId!;
    final _Doubt? doubt = _doubt;
    final bool resend = doubt != null;
    final CancelReason reason = doubt?.reason ?? state.reason!;
    final String label = doubt?.label ?? state.reasonLabel!;
    final String key = doubt?.key ?? IdempotencyKey.generate();
    final String? userId = _userId;
    final int generation = _generation;
    final int token = _token;
    _offlineDuringSend = null;
    // Posé avant tout `await` : un second toucher pendant l'envoi est ignoré.
    state = state.copyWith(phase: CancelPhase.sending);
    CancelResult result;
    try {
      result = await _gateway.cancel(rideId, reason: label, idempotencyKey: key);
    } on SessionChanged {
      // La session a changé pendant l'appel : la clé n'est jamais rejouée sous une autre
      // session. Un doute déjà gardé reste gardé (même compte seulement, voir la purge).
      result = const CancelRefused(CancelRefusal.sessionRequired);
    } on Object {
      // Erreur interne : l'annulation a pu partir, rien n'est affirmé, la clé est gardée.
      result = const CancelUnconfirmed(CancelDoubtCause.network);
    }
    if (!ref.mounted || generation != _generation) return;
    final bool offline = _endSend();
    // Écran de cette ouverture encore là ; ou, à défaut, la même course rouverte depuis.
    final bool shown = _active && state.rideId == rideId && token == _token;
    final bool sameRideShown = _active && state.rideId == rideId;
    switch (result) {
      case CancelDone(:final TrackedRide? ride):
        // Succès : le doute de CETTE course est levé, la clé est épuisée. Une réponse
        // tardive d'une autre course ne touche pas le doute gardé pour la course suivie.
        if (_doubt?.rideId == rideId) _doubt = null;
        if (sameRideShown) {
          state = state.copyWith(phase: CancelPhase.done, clearDoubt: true, offline: offline);
        }
        _showCancelledRide(ride);
      case CancelNotCancellable():
        // Un doute éventuel n'est pas levé : ce refus ne dit rien du premier envoi.
        if (shown) {
          state = state.copyWith(
            phase: CancelPhase.notCancellable,
            resent: resend,
            offline: offline,
          );
        }
      case CancelRefused(:final CancelRefusal refusal):
        // Refus définitif : la clé de cet envoi est épuisée, le doute éventuel reste.
        if (shown) {
          state = state.copyWith(
            phase: CancelPhase.refused,
            refusal: refusal,
            resent: resend,
            offline: offline,
          );
        }
      case CancelUnconfirmed(:final CancelDoubtCause cause):
        // La clé et la raison sont gardées : le renvoi repart à l'identique. Réponse reçue
        // après la fermeture de l'écran : le doute n'est gardé que si la course n'est pas
        // finie et si une autre course n'a pas son propre doute.
        final TrackedRide? followed = ref.read(rideTrackingProvider).ride;
        final bool finished =
            followed != null && followed.id == rideId && cancelRideEnded(followed);
        final _Doubt? other = _doubt;
        final bool otherRideDoubt = other != null && other.rideId != rideId;
        if (finished || (!sameRideShown && otherRideDoubt)) break;
        _doubt =
            doubt?.withCause(cause) ??
            _Doubt(
              rideId: rideId,
              userId: userId,
              key: key,
              reason: reason,
              label: label,
              cause: cause,
            );
        if (sameRideShown) {
          // L'état affiché suit toujours le doute gardé : même raison, même cause.
          state = state.copyWith(
            reason: reason,
            reasonLabel: label,
            phase: CancelPhase.choosing,
            doubt: cause,
            offline: offline,
          );
        }
    }
  }

  /// Montre la course annulée dans le suivi : la course rendue par le cœur, sinon une
  /// relecture.
  void _showCancelledRide(TrackedRide? ride) {
    final RideTrackingController tracking = ref.read(rideTrackingProvider.notifier);
    if (ride != null) tracking.applyRide(ride);
    if (ref.read(rideTrackingProvider).ride?.isClosed != true) unawaited(tracking.refresh());
  }

  /// Quitte l'écran (« Retour au suivi », geste « retour » du système). Sans effet pendant
  /// l'envoi. Après une annulation non confirmée ou un refus, la course est relue : une
  /// relecture RÉUSSIE de la course levée le doute ; sans réseau, il reste.
  ///
  /// [token] : jeton de l'ouverture de l'écran qui quitte ([CancelController.token] à son
  /// ouverture). Sans effet si une ouverture plus récente a pris le relais. Fermé pendant
  /// l'envoi (la course a fini sous l'écran), le parcours est libéré tout de suite : la
  /// réponse attendue sera traitée plus tard, sans toucher un autre écran.
  Future<void> leave([int? token]) async {
    if (!_active || (token != null && token != _token)) return;
    final int mine = _token;
    if (state.phase == CancelPhase.sending) {
      _active = false;
      _token++;
      unawaited(_network?.cancel());
      _network = null;
      return;
    }
    final CancelPhase phase = state.phase;
    // Seul le doute de la course de cet écran compte ici.
    final _Doubt? kept = _doubt;
    final _Doubt? doubt = kept != null && kept.rideId == state.rideId ? kept : null;
    _active = false;
    unawaited(_network?.cancel());
    _network = null;
    if (doubt == null && phase != CancelPhase.notCancellable && phase != CancelPhase.refused) {
      return;
    }
    final RideTrackingController tracking = ref.read(rideTrackingProvider.notifier);
    final bool read = await tracking.reload();
    // Écran rouvert pendant la relecture : il montre le doute, le doute reste (même clé).
    if (!read || !ref.mounted || mine != _token) return;
    // La relecture a répondu pour la course suivie : l'état du cœur fait foi.
    if (doubt != null &&
        identical(_doubt, doubt) &&
        ref.read(rideTrackingProvider).ride?.id == doubt.rideId) {
      _doubt = null;
    }
  }
}
