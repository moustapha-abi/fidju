import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'queue_gateway.dart';
import 'queue_models.dart';
import 'queue_state.dart';

/// Écran « En attente d'envoi » : la file locale vue depuis le bandeau « Hors réseau »
/// (ADR 0014, point 4 ; proposition 34 du design).
///
/// Règles :
/// - l'écran ne fait que lire et relancer : aucune action ne se supprime ici ;
/// - une ligne passe à « Envoyée » seulement sur le résultat définitif de la file
///   (le serveur a accepté l'action), jamais parce qu'elle a disparu de la liste ;
/// - une action que le serveur refuse au renvoi passe à « Refusée » : la file la retire
///   et l'écran n'affirme rien sur la suite (question ouverte de la proposition 34) ;
/// - « Réessayer l'envoi » relance toute la file ; sans réseau, l'écran le dit et
///   aucune action n'est perdue ;
/// - aucune durée, aucun délai ni aucune règle d'expiration n'est connu de cet écran.
class QueueController extends Notifier<QueueState> {
  StreamSubscription<List<OutboxPendingAction>>? _pending;
  StreamSubscription<OutboxOutcome>? _outcomes;

  /// Actions vues depuis l'ouverture de l'écran, dans l'ordre de mise en file.
  final List<OutboxPendingAction> _known = <OutboxPendingAction>[];

  /// Résultat définitif connu, par clé d'idempotence.
  final Map<String, QueueLineStatus> _final = <String, QueueLineStatus>{};

  /// Résultats reçus pour une action pas encore vue dans la liste (le premier instantané
  /// peut arriver après le résultat). Rapprochés des actions du compte courant dès
  /// qu'elles apparaissent ; mémoire bornée à [_maxEarly] entrées, les plus anciennes
  /// d'abord écartées.
  final Map<String, QueueLineStatus> _early = <String, QueueLineStatus>{};
  static const int _maxEarly = 64;

  /// Clés encore gardées dans la file à la dernière lecture.
  Set<String> _present = <String>{};

  /// Une action vue a été retirée de [_known] sans résultat (âge maximal dépassé) : la
  /// trace ne s'efface pas avec elle. Remis à zéro avec [_known] (ouverture, fin de session).
  bool _leftUnsent = false;

  /// Avance à chaque `build()` : un renvoi parti avant un rebuild est ignoré à son retour.
  int _generation = 0;

  @override
  QueueState build() {
    ref.onDispose(_cancel);
    // `invalidate` relance `build()` sur la MÊME instance : les champs privés survivent.
    _generation++;
    _known.clear();
    _leftUnsent = false;
    _final.clear();
    _early.clear();
    _present = <String>{};
    return const QueueState();
  }

  void _cancel() {
    unawaited(_pending?.cancel());
    unawaited(_outcomes?.cancel());
    _pending = null;
    _outcomes = null;
  }

  /// Ouvre l'écran : repart d'une liste neuve et suit la file. Les résultats sont
  /// écoutés avant la liste, pour qu'aucun ne se perde.
  void open() {
    _cancel();
    _known.clear();
    _leftUnsent = false;
    _final.clear();
    _early.clear();
    _present = <String>{};
    state = const QueueState();
    final QueueGateway gateway = ref.read(queueGatewayProvider);
    _outcomes = gateway.outcomes.listen(_onOutcome);
    _pending = gateway.watchPending().listen(_onPending, onError: (Object _) {});
  }

  /// Ferme l'écran : plus rien n'est suivi (l'état reste lisible jusqu'à la sortie de
  /// l'écran ; [open] le remet à zéro).
  void close() => _cancel();

  void _onPending(List<OutboxPendingAction> actions) {
    if (!ref.mounted) return;
    _present = actions.map((OutboxPendingAction a) => a.idempotencyKey).toSet();
    for (final OutboxPendingAction action in actions) {
      if (!_known.any((OutboxPendingAction k) => k.idempotencyKey == action.idempotencyKey)) {
        _known.add(action);
        final QueueLineStatus? early = _early.remove(action.idempotencyKey);
        if (early != null) _final[action.idempotencyKey] = early;
      }
    }
    _publish(loaded: true);
  }

  void _onOutcome(OutboxOutcome outcome) {
    if (!ref.mounted) return;
    if (_record(outcome)) _publish();
  }

  /// Retient le résultat d'une action vue par l'écran ; faux pour une action pas encore
  /// vue (son résultat est gardé en attente de la liste, voir [_early]).
  bool _record(OutboxOutcome outcome) {
    final String key = outcome.idempotencyKey;
    final QueueLineStatus status = outcome.result is Sent ? QueueLineStatus.sent : QueueLineStatus.refused;
    if (!_known.any((OutboxPendingAction k) => k.idempotencyKey == key)) {
      _early.remove(key);
      _early[key] = status;
      while (_early.length > _maxEarly) {
        _early.remove(_early.keys.first);
      }
      return false;
    }
    _final[key] = status;
    return true;
  }

  /// Une action sortie de la file sans résultat connu (purgée à l'âge maximal, ou
  /// résultat pas encore arrivé) ne s'affiche pas : elle n'est ni « Envoyée » ni
  /// « Refusée ». Si son résultat arrive ensuite, la ligne réapparaît avec ce résultat.
  bool _shown(OutboxPendingAction a) =>
      _present.contains(a.idempotencyKey) || _final.containsKey(a.idempotencyKey);

  void _publish({bool? loaded, bool? retrying, QueueNotice? notice}) {
    state = state.copyWith(
      loaded: loaded,
      retrying: retrying,
      notice: notice,
      // Une action sortie de la liste sans résultat, retirée ou encore cachée en attente
      // de son résultat, interdit « tout est envoyé ».
      leftUnsent: _leftUnsent || _known.any((OutboxPendingAction a) => !_shown(a)),
      lines: <QueueLine>[
        for (final OutboxPendingAction action in _known.where(_shown))
          QueueLine.fromAction(
            action,
            status: _final[action.idempotencyKey] ?? QueueLineStatus.waiting,
          ),
      ],
    );
  }

  /// « Réessayer l'envoi » : relance l'envoi de la file. Si des actions restent
  /// gardées, dit pourquoi : « Toujours pas de réseau. » sans réseau, sinon que les
  /// actions n'ont pas pu partir. Rien n'est supprimé.
  Future<void> retry() async {
    if (state.retrying || !state.loaded) return;
    final int generation = _generation;
    _publish(retrying: true, notice: QueueNotice.none);
    List<OutboxOutcome> outcomes = <OutboxOutcome>[];
    try {
      outcomes = await ref.read(queueGatewayProvider).retry();
    } on Object {
      // Les actions restent en file : le renvoi n'a rien perdu.
    }
    if (!ref.mounted || generation != _generation) return;
    outcomes.forEach(_record);
    // Une action sortie de la file sans résultat (âge maximal dépassé) n'est pas
    // « envoyée » : elle ne figure plus dans la liste.
    if (_known.any((OutboxPendingAction a) => !_shown(a))) _leftUnsent = true;
    _known.removeWhere((OutboxPendingAction a) => !_shown(a));
    bool online;
    try {
      online = await ref.read(networkStatusProvider).isOnline;
    } on Object {
      // État du réseau illisible : on ne l'affirme pas.
      online = true;
    }
    if (!ref.mounted || generation != _generation) return;
    _publish(retrying: false, notice: QueueNotice.none);
    if (state.waitingCount > 0) {
      state = state.copyWith(notice: online ? QueueNotice.stillWaiting : QueueNotice.stillOffline);
    }
  }
}

/// État de l'écran « En attente d'envoi ».
final NotifierProvider<QueueController, QueueState> queueControllerProvider =
    NotifierProvider<QueueController, QueueState>(QueueController.new);
