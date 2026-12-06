import 'dart:convert';

import 'outbox_database.dart';

/// Vue en lecture seule d'une action gardée dans la file locale, pour l'écran
/// « En attente d'envoi » (ADR 0014, point 4).
///
/// Ne porte aucun secret d'authentification (la file n'en garde pas). Le corps est
/// celui de la requête : à lire pour en tirer un repère (un montant, par exemple),
/// jamais à journaliser ni à garder.
class OutboxPendingAction {
  const OutboxPendingAction({
    required this.idempotencyKey,
    required this.method,
    required this.path,
    required this.createdAt,
    this.occurredAt,
    this.body,
    this.attempts = 0,
    this.lastErrorCode,
  });

  /// Lit une ligne de la file. Un corps illisible donne un corps `null`.
  factory OutboxPendingAction.fromEntry(OutboxEntry entry) {
    Object? body;
    final String? raw = entry.body;
    if (raw != null) {
      try {
        body = jsonDecode(raw);
      } on FormatException {
        body = null;
      }
    }
    return OutboxPendingAction(
      idempotencyKey: entry.idempotencyKey,
      method: entry.method,
      path: entry.path,
      createdAt: entry.createdAt.toUtc(),
      occurredAt: entry.occurredAt?.toUtc(),
      body: body,
      attempts: entry.attempts,
      lastErrorCode: entry.lastErrorCode,
    );
  }

  /// Clé d'idempotence de l'action : son résultat se reconnaît sur `OutboxRepository.outcomes`.
  final String idempotencyKey;
  final String method;

  /// Chemin concret de la requête (avec les identifiants en clair).
  final String path;

  /// Heure de mise en file (UTC).
  final DateTime createdAt;

  /// Heure de l'action sur l'appareil, si l'appelant l'a fournie (UTC).
  final DateTime? occurredAt;

  /// Corps JSON décodé, `null` sans corps ou si illisible.
  final Object? body;

  final int attempts;

  /// Dernier code d'erreur d'un renvoi : code métier du cœur, `NETWORK` ou statut HTTP.
  final String? lastErrorCode;
}
