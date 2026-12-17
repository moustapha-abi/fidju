import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../ride/tracking/ride_tracking.dart';
import '../ride/tracking/tracked_ride.dart';
import 'rate_gateway.dart';
import 'rate_models.dart';
import 'rate_state.dart';

/// Commentaire à envoyer : `null` quand il est vide ou blanc (le cœur le traite comme absent),
/// sinon le texte tel que saisi.
String? rateCommentToSend(String comment) => comment.trim().isEmpty ? null : comment;

/// Nombre de caractères du commentaire, comme le compte le cœur (points de code).
int rateCommentLength(String comment) => comment.runes.length;

/// Note de la course par le passager (L1-SAF-02, issue #704, partie 2 ; maquette :
/// proposition 62 du design).
///
/// Règles :
/// - la note n'est offerte que sur « Course payée » (`PAYEE`) : l'état suit la course
///   suivie et repart à neuf quand elle change ou que la session change ;
/// - la note part en appel direct, jamais en file locale : sans réseau, « Envoyer et
///   terminer » est inactif et rien n'est gardé ([RateState.canSend] est le seul endroit de
///   cette règle) ;
/// - « enregistrée » n'est affiché que sur la réponse `201` du cœur ;
/// - **doute gardé** : une note partie sans réponse laisse « Note non confirmée ». La même
///   clé d'idempotence, la même note et le même commentaire servent à chaque renvoi : étoiles
///   et champ sont verrouillés, car un autre contenu sous la même clé serait refusé ;
/// - la clé est créée à la première tentative et gardée en mémoire seulement, tant que
///   l'écran est ouvert : elle n'est écrite nulle part, et quitter l'écran la perd (la note
///   n'est pas reproposée) ;
/// - la note et le commentaire sont des données du passager : ils restent dans cet état,
///   n'entrent dans aucun journal ni aucune exception, et ne sont jamais persistés.
///
/// Écrit à la main, sans générateur : le fournisseur est libéré quand l'écran se ferme.
class RateRideController extends Notifier<RateState> {
  /// Clé d'idempotence de l'essai en cours ; `null` avant la première tentative. Jamais
  /// persistée.
  String? _key;

  StreamSubscription<bool>? _network;

  /// Dernier état du réseau reçu pendant un envoi (`true` : sans réseau), appliqué à la fin.
  bool? _offlineDuringSend;

  /// Avance à chaque `build()` : une réponse partie avant est ignorée (autre course, autre
  /// session).
  int _generation = 0;

  @override
  RateState build() {
    ref.onDispose(() => unawaited(_network?.cancel()));
    _generation++;
    _key = null;
    _network = null;
    _offlineDuringSend = null;
    // La course payée suivie : une autre course, ou aucune, repart à neuf.
    final String? rideId = ref.watch(
      rideTrackingProvider.select((TrackingState s) {
        final TrackedRide? ride = s.ride;
        return ride != null && ride.stage == TrackingStage.paid ? ride.id : null;
      }),
    );
    // Le compte connecté : une autre session ne reprend jamais la note ni sa clé.
    ref.watch(
      sessionControllerProvider.select((AsyncValue<SessionState> s) {
        final SessionState? session = s.value;
        return session is SessionSignedIn ? session.userId : null;
      }),
    );
    if (rideId == null) return const RateState();
    try {
      _network = ref
          .read(networkStatusProvider)
          .onlineChanges
          .listen(_onNetwork, onError: (Object _) {});
    } on Object {
      // Flux illisible : on ne bloque pas le passager.
    }
    unawaited(_syncNetwork());
    return RateState(rideId: rideId);
  }

  RateGateway get _gateway => ref.read(rateGatewayProvider);

  /// Touche l'étoile [score] (1 à 5). Sans effet pendant l'envoi ni sous un doute gardé.
  void setScore(int score) {
    if (!state.canEdit || score < 1 || score > 5) return;
    state = state.copyWith(score: score);
  }

  /// Remplace le commentaire. Sans effet pendant l'envoi ni sous un doute gardé ; au-delà de
  /// 1 000 caractères, le surplus est coupé.
  void setComment(String comment) {
    if (!state.canEdit) return;
    final String kept = rateCommentLength(comment) > rateCommentMaxLength
        ? String.fromCharCodes(comment.runes.take(rateCommentMaxLength))
        : comment;
    state = state.copyWith(comment: kept);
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
    if (state.rideId == null) return;
    // Pendant l'envoi, l'état affiché ne change pas, mais le dernier état du réseau est
    // retenu : il s'applique à la fin de l'appel.
    if (state.phase == RatePhase.sending) {
      _offlineDuringSend = offline;
      return;
    }
    if (state.offline == offline || state.phase == RatePhase.saved) return;
    state = state.copyWith(offline: offline);
  }

  /// Fin de l'appel : l'état du réseau le plus récent, reçu pendant l'envoi ou, à défaut,
  /// celui déjà affiché.
  bool _endSend() {
    final bool offline = _offlineDuringSend ?? state.offline;
    _offlineDuringSend = null;
    return offline;
  }

  /// « Envoyer et terminer », ou « Réessayer l'envoi » quand la note reste non confirmée
  /// (même clé, même contenu). Sans effet sans étoile, sans réseau, ou si un envoi est en
  /// cours ([RateState.canSend]).
  Future<void> send() async {
    if (!state.canSend) return;
    final String rideId = state.rideId!;
    final int score = state.score!;
    final String? comment = rateCommentToSend(state.comment);
    final bool resend = _key != null;
    // Créée à la première tentative, reprise telle quelle au renvoi.
    final String key = _key ??= IdempotencyKey.generate();
    final int generation = _generation;
    _offlineDuringSend = null;
    // Posé avant tout `await` : un second toucher pendant l'envoi est ignoré.
    state = state.copyWith(phase: RatePhase.sending);
    RateResult result;
    try {
      result = await _gateway.rate(rideId, score: score, comment: comment, idempotencyKey: key);
    } on SessionChanged {
      // La session a changé pendant l'appel : la clé n'est jamais rejouée sous une autre
      // session.
      result = const RateRefused(RateRefusal.sessionRequired);
    } on Object {
      // Erreur interne : la note a pu partir, rien n'est affirmé, la clé est gardée.
      result = const RateUnconfirmed(RateDoubtCause.network);
    }
    if (!ref.mounted || generation != _generation) return;
    final bool offline = _endSend();
    switch (result) {
      case RateDone():
        _key = null;
        state = state.copyWith(phase: RatePhase.saved, clearDoubt: true, offline: offline);
      case RateRefused(:final RateRefusal refusal):
        // Refus définitif : la clé de cet envoi est épuisée.
        _key = null;
        state = state.copyWith(
          phase: RatePhase.refused,
          refusal: refusal,
          resent: resend,
          clearDoubt: true,
          offline: offline,
        );
      case RateUnconfirmed(:final RateDoubtCause cause):
        // La clé, la note et le commentaire sont gardés : le renvoi repart à l'identique.
        state = state.copyWith(phase: RatePhase.editing, doubt: cause, offline: offline);
    }
  }
}

/// Note de la course payée suivie. Libéré à la fermeture de l'écran : la clé et la note ne
/// survivent pas à l'écran (la note n'est pas reproposée).
final NotifierProvider<RateRideController, RateState> rateRideProvider =
    NotifierProvider.autoDispose<RateRideController, RateState>(RateRideController.new);
