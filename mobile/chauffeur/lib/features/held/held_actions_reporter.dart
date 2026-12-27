import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';

import 'held_actions_report_gateway.dart';
import 'held_report.dart';

/// Construit et envoie le signalement des actions gardées, un à la fois et dans l'ordre.
///
/// Un signalement resté sans réponse est renvoyé tel quel avec sa clé, tant que ce que le
/// téléphone garde n'a pas changé et que la clé a moins de [keyMaxAge] ; sinon un
/// signalement à jour le remplace, sous une nouvelle clé. Les totaux des suppressions ne
/// sont retenus comme reçus qu'après un `204`.
///
/// Pas encore branché : aucun envoi n'est planifié tant que l'app n'a pas de jeton `TABLET`.
/// `Retry-After` est rendu à l'appelant, qui planifiera les envois.
class HeldActionsReporter {
  HeldActionsReporter({
    required this._store,
    required this._purgeExpired,
    required this._gateway,
    DateTime Function()? now,
    this.keyMaxAge = const Duration(hours: 72),
  }) : _now = now ?? DateTime.now;

  final OutboxStore _store;

  /// Supprime (et compte) les actions trop anciennes : `OutboxProcessor.purgeExpired`.
  final Future<int> Function() _purgeExpired;
  final HeldActionsReportGateway _gateway;
  final DateTime Function() _now;

  /// Conservation des clés d'idempotence par le cœur.
  final Duration keyMaxAge;

  _Pending? _pending;
  Future<void> _tail = Future<void>.value();

  /// Envoie le signalement complet de ce qui est gardé maintenant.
  Future<HeldReportResult> send() {
    final Completer<HeldReportResult> done = Completer<HeldReportResult>();
    _tail = _tail.then((_) async {
      try {
        done.complete(await _send());
      } on Object catch (error, stack) {
        done.completeError(error, stack);
      }
    });
    return done.future;
  }

  Future<HeldReportResult> _send() async {
    await _purgeExpired();
    final DateTime now = _now().toUtc();
    final HeldReport fresh = buildHeldReport(await _store.heldSnapshot(now: now), reportedAt: now);
    _Pending? pending = _pending;
    if (pending == null || now.difference(pending.since) >= keyMaxAge || !pending.report.sameContentAs(fresh)) {
      pending = _Pending(fresh, IdempotencyKey.generate(), now);
      _pending = pending;
    }
    final HeldReportResult result = await _gateway.send(pending.report.body, idempotencyKey: pending.key);
    switch (result) {
      case HeldReportAccepted():
        await _store.acknowledgeHeldExpired(pending.report.sentExpired);
        _pending = null;
      case HeldReportRejected():
        _pending = null;
      case HeldReportRetry() || HeldReportAuthRequired() || HeldReportForbidden():
        break;
    }
    return result;
  }
}

/// Signalement envoyé sans réponse définitive.
class _Pending {
  const _Pending(this.report, this.key, this.since);

  final HeldReport report;
  final String key;

  /// Premier envoi sous [key].
  final DateTime since;
}
