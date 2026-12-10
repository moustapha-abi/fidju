import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../ride/ride_controller.dart' show rideControllerProvider;
import '../ride/ride_models.dart';
import 'cancel_gateway.dart';
import 'cancel_state.dart';

/// Intervalle de relecture de l'état du réseau tant que l'écran d'annulation se croit sans
/// réseau : le système peut garder une interface active alors que le cœur ne répond pas, et
/// ne signale alors aucun retour. Remplaçable en test.
final Provider<Duration> cancelNetworkPollProvider = Provider<Duration>(
  (Ref ref) => const Duration(seconds: 3),
);

/// Annulation de la course par le chauffeur, avec un motif obligatoire (L1-RID-04, partie
/// chauffeur ; maquette : point 19 du README du design, issue #301).
///
/// Règles :
/// - l'annulation est offerte en `ACCEPTEE` et en `SUR_PLACE` seulement (jamais en
///   `EN_COURSE`, c'est l'écran de la course qui décide du bouton) ;
/// - le motif est un texte libre de 1 à 500 caractères ; un motif fait seulement d'espaces
///   est vide. Le texte envoyé est le motif sans les espaces de bord ;
/// - le corps de la demande ne porte que `reason` : jamais de position ;
/// - la demande part en appel direct, jamais en file locale : sans réseau, « Confirmer »
///   est inactif et rien n'est gardé sur le téléphone ([CancelState.canConfirm] est le seul
///   endroit de cette règle, choix ouvert signalé au product owner) ;
/// - « annulée » n'est affiché que sur la réponse `200` du cœur ;
/// - la clé d'idempotence est générée une fois par essai et gardée tant que le cœur n'a pas
///   répondu définitivement : un renvoi après une coupure ou une panne la réutilise, donc
///   une seule annulation est enregistrée. Un motif modifié est un autre essai ;
/// - le motif est une donnée personnelle possible : il reste en mémoire dans cet état seul,
///   n'est écrit dans aucun journal ni aucune exception, et n'est jamais persisté. Il est
///   vidé à la fermeture de l'écran ([close]) et à la fin de session (`ServiceScopeListener`).
class CancelController extends Notifier<CancelState> {
  String? _key;

  /// Course et motif auxquels appartient la clé gardée.
  String? _keyedRideId;
  String? _keyedReason;

  StreamSubscription<bool>? _network;
  Timer? _poll;

  /// Avance à chaque `build()` et à chaque fermeture : une réponse partie avant est ignorée.
  int _generation = 0;

  @override
  CancelState build() {
    // La passerelle est lue à l'envoi (`ref.read`), jamais observée ici : un changement du
    // fournisseur ne doit pas reconstruire le contrôleur ni vider la saisie.
    ref.onDispose(_stopNetwork);
    // `invalidate` relance `build()` sur la MÊME instance : les champs privés survivent,
    // donc la clé et le motif gardés d'un chauffeur ne doivent pas servir au suivant.
    _generation++;
    _stopNetwork();
    _key = null;
    _keyedRideId = null;
    _keyedReason = null;
    return const CancelState();
  }

  CancelGateway get _gateway => ref.read(cancelGatewayProvider);

  /// Ouvre l'annulation de [ride] (`ACCEPTEE` ou `SUR_PLACE`), motif vide.
  void open(DriverRide ride) {
    _generation++;
    state = CancelState(
      rideId: ride.id,
      rideStatus: ride.status,
      pickupLabel: ride.pickupLabel,
      passengerName: ride.passengerName,
    );
    _stopNetwork();
    try {
      _network = ref.read(networkStatusProvider).onlineChanges.listen(
        (bool online) => _setOnline(online),
        // Un état du réseau illisible ne bloque pas le chauffeur.
        onError: (Object _) {},
      );
    } on Object {
      _network = null;
    }
    unawaited(_syncNetwork());
  }

  /// Numéro du parcours en cours : l'écran le garde à son ouverture pour ne vider, à sa
  /// fermeture, que son propre parcours.
  int get session => _generation;

  /// Ferme le parcours sans rien annuler : motif, clé et abonnements sont libérés. Avec
  /// [session], sans effet si un autre parcours s'est ouvert depuis.
  void close({int? session}) {
    if (!ref.mounted || (session != null && session != _generation)) return;
    _generation++;
    _stopNetwork();
    _key = null;
    _keyedRideId = null;
    _keyedReason = null;
    state = const CancelState();
  }

  void _stopNetwork() {
    unawaited(_network?.cancel());
    _network = null;
    _poll?.cancel();
    _poll = null;
  }

  Future<void> _syncNetwork() async {
    bool online;
    try {
      online = await ref.read(networkStatusProvider).isOnline;
    } on Object {
      online = true;
    }
    if (!ref.mounted) return;
    _setOnline(online);
  }

  void _setOnline(bool online) {
    if (!ref.mounted || state.rideId == null || state.online == online) return;
    // Pendant l'envoi et une fois l'issue connue, l'état du réseau ne change rien.
    if (state.phase != CancelPhase.editing) return;
    state = state.copyWith(online: online);
    _poll?.cancel();
    _poll = null;
    if (!online) {
      _poll = Timer.periodic(
        ref.read(cancelNetworkPollProvider),
        (Timer _) => unawaited(_syncNetwork()),
      );
    }
  }

  /// Le motif change (saisie du chauffeur). Sans effet pendant l'envoi ni hors saisie.
  void setReason(String reason) {
    if (state.rideId == null || state.phase != CancelPhase.editing || state.reasonLocked) return;
    final String clamped = reason.length > cancelReasonMaxLength
        ? reason.substring(0, cancelReasonMaxLength)
        : reason;
    state = state.copyWith(reason: clamped, clearFailure: true);
  }

  /// « Confirmer l'annulation ». Sans effet si le motif est vide, sans réseau, ou si un
  /// envoi est en cours ([CancelState.canConfirm]).
  Future<void> confirm() async {
    if (!state.canConfirm) return;
    final String rideId = state.rideId!;
    final String reason = state.trimmedReason;
    if (_key == null || _keyedRideId != rideId || _keyedReason != reason) {
      _key = IdempotencyKey.generate();
      _keyedRideId = rideId;
      _keyedReason = reason;
    }
    final String key = _key!;
    final int generation = _generation;
    // Posé avant tout `await` : un second toucher pendant l'envoi est ignoré.
    state = state.copyWith(phase: CancelPhase.sending, clearFailure: true);
    final CancelResult result;
    try {
      result = await _gateway.cancel(rideId, reason: reason, idempotencyKey: key);
    } on Object {
      if (!_current(generation, rideId)) return;
      // Erreur interne : l'annulation a pu partir, la clé est gardée, rien n'est affirmé.
      state = state.copyWith(
        phase: CancelPhase.editing,
        failure: CancelFailure.unexpected,
        reasonLocked: true,
      );
      return;
    }
    if (!_current(generation, rideId)) return;
    switch (result) {
      case CancelDone():
        _forgetKey();
        state = state.copyWith(reason: '', phase: CancelPhase.done, clearFailure: true);
      case CancelNotCancellable(:final String? traceId):
        _forgetKey();
        state = state.copyWith(
          reason: '',
          phase: CancelPhase.notCancellable,
          traceId: traceId,
          clearFailure: true,
        );
        // L'app relit la course : son écran montrera l'état réel.
        if (ref.exists(rideControllerProvider)) {
          unawaited(ref.read(rideControllerProvider.notifier).reload());
        }
      case CancelRefused(:final CancelFailure failure, :final String? traceId):
        // Refus définitif : la clé de cet essai est épuisée.
        _forgetKey();
        state = state.copyWith(
          phase: CancelPhase.editing,
          failure: failure,
          traceId: traceId,
          reasonLocked: false,
        );
      case CancelRetry(:final bool offline, :final CancelFailure? failure, :final String? traceId):
        // La clé est gardée : un nouveau toucher sur le même motif la réutilise.
        state = state.copyWith(phase: CancelPhase.editing, reasonLocked: true);
        if (offline) {
          _setOnline(false);
        } else {
          state = state.copyWith(failure: failure ?? CancelFailure.serverBusy, traceId: traceId);
        }
    }
  }

  bool _current(int generation, String rideId) =>
      ref.mounted && generation == _generation && state.rideId == rideId;

  void _forgetKey() {
    _key = null;
    _keyedRideId = null;
    _keyedReason = null;
  }
}

/// État du parcours d'annulation de la course.
final NotifierProvider<CancelController, CancelState> cancelControllerProvider =
    NotifierProvider<CancelController, CancelState>(CancelController.new);
