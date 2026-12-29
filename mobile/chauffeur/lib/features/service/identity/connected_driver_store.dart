import 'dart:convert';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/secure_store.dart';

/// Texte « Prénom N. » du chauffeur connecté, gardé sur le téléphone pour être affiché sans
/// réseau (issue #837). Rien d'autre n'est écrit : ni numéro, ni nom entier. Il est rattaché
/// au compte de la session, et effacé à chaque fin de session (`ServiceScopeListener`).
/// Aucune méthode ne lève.
abstract interface class ConnectedDriverStore {
  /// Compte connecté ; `null` sans session.
  Future<String?> currentUserId();

  /// Texte gardé pour le compte connecté ; `null` s'il n'y en a pas, s'il est celui d'un
  /// autre compte ou illisible (effacé), ou si le stockage ne répond pas.
  Future<String?> read();

  /// Garde [label] pour le compte [userId], seulement s'il est encore connecté.
  Future<void> write({required String userId, required String label});

  /// Efface le texte. Ne lit pas la session.
  Future<void> clear();
}

/// [ConnectedDriverStore] dans le stockage sécurisé du téléphone, celui des jetons (une
/// seule entrée). Les opérations passent l'une après l'autre, dans l'ordre des appels : un
/// effacement demandé après une écriture la défait.
class SecureConnectedDriverStore implements ConnectedDriverStore {
  SecureConnectedDriverStore(this._storage, this._currentUserId);

  static const String key = 'fidju.session.driver_label';

  final SecureKeyValueStore _storage;
  final Future<String?> Function() _currentUserId;

  Future<void> _tail = Future<void>.value();

  Future<T> _serial<T>(Future<T> Function() operation) {
    final Future<T> next = _tail.then((_) => operation());
    _tail = next.then((_) {}, onError: (Object _) {});
    return next;
  }

  @override
  Future<String?> currentUserId() async {
    try {
      return await _currentUserId();
    } on Object {
      return null;
    }
  }

  @override
  Future<String?> read() => _serial<String?>(() async {
    try {
      final String? raw = await _storage.read(key);
      if (raw == null) return null;
      final String? userId = await _currentUserId();
      // Session pas connue : rien n'est rendu.
      if (userId == null) return null;
      final String? label = _labelOf(raw, userId);
      if (label == null) await _storage.delete(key);
      return label;
    } on Object {
      return null;
    }
  });

  @override
  Future<void> write({required String userId, required String label}) => _serial<void>(() async {
    try {
      if (await _currentUserId() != userId) return;
      await _storage.write(key, jsonEncode(<String, String>{'user': userId, 'label': label}));
    } on Object {
      // Au mieux : sans écriture, le nom est relu au prochain retour du réseau.
    }
  });

  @override
  Future<void> clear() => _serial<void>(() async {
    try {
      await _storage.delete(key);
    } on Object {
      // Au mieux ; le texte d'un autre compte est de toute façon écarté à la lecture.
    }
  });

  static String? _labelOf(String raw, String userId) {
    try {
      final Object? json = jsonDecode(raw);
      if (json is! Map<String, Object?> || json['user'] != userId) return null;
      final Object? label = json['label'];
      return label is String && label.isNotEmpty ? label : null;
    } on FormatException {
      return null;
    }
  }
}

/// Rien n'est lu ni gardé : réglage par défaut des composants et des tests sans branchement.
/// L'app branche le stockage sécurisé par [secureConnectedDriverStore].
class NoConnectedDriverStore implements ConnectedDriverStore {
  const NoConnectedDriverStore();

  @override
  Future<String?> currentUserId() async => null;

  @override
  Future<String?> read() async => null;

  @override
  Future<void> write({required String userId, required String label}) async {}

  @override
  Future<void> clear() async {}
}

final Provider<ConnectedDriverStore> connectedDriverStoreProvider = Provider<ConnectedDriverStore>(
  (Ref ref) => const NoConnectedDriverStore(),
);

/// Branchement de l'app : stockage sécurisé du téléphone, compte de la session.
ConnectedDriverStore secureConnectedDriverStore(Ref ref) =>
    SecureConnectedDriverStore(ref.watch(chauffeurSecureStoreProvider), () async {
      final SessionState? session = await ref.read(sessionControllerProvider.future);
      return session is SessionSignedIn ? session.userId : null;
    });
