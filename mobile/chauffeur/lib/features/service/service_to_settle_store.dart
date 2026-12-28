import 'dart:async';
import 'dart:convert';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/secure_store.dart';

/// Trace d'un service fermé ailleurs dont la fin de session reste à faire, gardée sur le téléphone pour
/// survivre à un redémarrage de l'app (`ServiceController`, « service à solder »).
///
/// Donnée minimale : l'identifiant du service et celui du compte qui l'avait, rien d'autre (ni montant,
/// ni véhicule, ni position). Elle n'est lue que sous le même compte ; sous un autre compte elle est
/// effacée sans être rendue. Aucune méthode ne lève : un stockage illisible revient à « rien à solder »
/// et ne bloque jamais l'accueil.
abstract interface class ServiceToSettleStore {
  /// Identifiant du service à solder pour le compte connecté ; `null` s'il n'y en a pas, si la trace est
  /// celle d'un autre compte (effacée), illisible (effacée) ou si le stockage ne répond pas.
  Future<String?> read();

  /// Garde [shiftId] pour le compte connecté. Sans compte connu, rien n'est écrit.
  Future<void> write(String shiftId);

  /// Efface la trace.
  Future<void> clear();
}

/// [ServiceToSettleStore] dans le stockage sécurisé du téléphone (une seule entrée). Les opérations
/// passent l'une après l'autre, dans l'ordre des appels : un effacement demandé après une écriture la défait.
class SecureServiceToSettleStore implements ServiceToSettleStore {
  SecureServiceToSettleStore(this._storage, this._currentUserId);

  static const String key = 'fidju.service.to_settle';

  final SecureKeyValueStore _storage;

  /// Compte connecté ; `null` quand la session n'en donne aucun.
  final Future<String?> Function() _currentUserId;

  Future<void> _tail = Future<void>.value();

  Future<T> _serial<T>(Future<T> Function() operation) {
    final Future<T> next = _tail.then((_) => operation());
    _tail = next.then((_) {}, onError: (Object _) {});
    return next;
  }

  @override
  Future<String?> read() => _serial<String?>(() async {
    try {
      final String? raw = await _storage.read(key);
      if (raw == null) return null;
      final String? userId = await _currentUserId();
      // Session pas connue : la trace n'est ni rendue ni effacée, elle servira au compte qui se connecte.
      if (userId == null) return null;
      final ({String userId, String shiftId})? kept = _parse(raw);
      if (kept == null || kept.userId != userId) {
        await _storage.delete(key);
        return null;
      }
      return kept.shiftId;
    } on Object {
      return null;
    }
  });

  @override
  Future<void> write(String shiftId) => _serial<void>(() async {
    try {
      final String? userId = await _currentUserId();
      if (userId == null) return;
      await _storage.write(key, jsonEncode(<String, String>{'user': userId, 'shift': shiftId}));
    } on Object {
      // Au mieux : sans trace, un redémarrage retrouve l'accueil comme avant.
    }
  });

  @override
  Future<void> clear() => _serial<void>(() async {
    try {
      await _storage.delete(key);
    } on Object {
      // Au mieux ; une trace d'un autre compte est de toute façon écartée à la lecture.
    }
  });

  static ({String userId, String shiftId})? _parse(String raw) {
    try {
      final Object? json = jsonDecode(raw);
      if (json is! Map<String, Object?>) return null;
      final Object? user = json['user'];
      final Object? shift = json['shift'];
      if (user is! String || user.isEmpty || shift is! String || shift.isEmpty) return null;
      return (userId: user, shiftId: shift);
    } on Object {
      return null;
    }
  }
}

/// Rien n'est gardé : réglage par défaut des composants et des tests sans branchement. L'app branche le
/// stockage sécurisé par [secureServiceToSettleStore] (`chauffeurAppOverrides`).
class NoServiceToSettleStore implements ServiceToSettleStore {
  const NoServiceToSettleStore();

  @override
  Future<String?> read() async => null;

  @override
  Future<void> write(String shiftId) async {}

  @override
  Future<void> clear() async {}
}

/// Trace du service à solder. Sans branchement, rien n'est gardé ; remplaçable en test.
final Provider<ServiceToSettleStore> serviceToSettleStoreProvider = Provider<ServiceToSettleStore>(
  (Ref ref) => const NoServiceToSettleStore(),
);

/// Branchement de l'app : stockage sécurisé du téléphone (celui des jetons), compte de la session.
ServiceToSettleStore secureServiceToSettleStore(Ref ref) =>
    SecureServiceToSettleStore(ref.watch(chauffeurSecureStoreProvider), () async {
      final SessionState? session = await ref.read(sessionControllerProvider.future);
      return session is SessionSignedIn ? session.userId : null;
    });
