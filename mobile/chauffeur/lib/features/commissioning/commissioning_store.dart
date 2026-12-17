import 'dart:convert';

import 'package:fidju_shared/fidju_shared.dart';

import '../auth/tablet_client_id.dart';

/// Ce que la mise en service a verrouillé : l'identifiant du client et l'empreinte de la clé
/// qui existait à ce moment.
class CommissioningRecord {
  const CommissioningRecord({required this.clientId, required this.fingerprint});

  final String clientId;

  /// SHA-256 de la clé publique DER, 64 caractères hexadécimaux minuscules.
  final String fingerprint;

  /// Ni l'identifiant ni l'empreinte ne sortent dans un journal ou un rapport d'erreur.
  @override
  String toString() => 'CommissioningRecord()';
}

/// L'identifiant est déjà verrouillé : aucune écriture ne le remplace (ADR 0087).
class CommissioningLockedException implements Exception {
  const CommissioningLockedException();

  @override
  String toString() => 'CommissioningLockedException';
}

/// L'enregistrement est illisible ou incohérent : il n'est pas réécrit.
class CommissioningStoreException implements Exception {
  const CommissioningStoreException();

  @override
  String toString() => 'CommissioningStoreException';
}

final RegExp _fingerprintPattern = RegExp(r'^[0-9a-f]{64}$');

/// Identifiant verrouillé du téléphone de test et empreinte de sa clé, dans le stockage
/// sécurisé (Android Keystore), en **une seule entrée** : l'identifiant n'existe jamais sans
/// l'empreinte de la clé qui l'accompagne, et inversement.
///
/// Aucune méthode n'efface ni ne remplace l'identifiant : [lock] refuse si un
/// enregistrement existe, [replaceFingerprint] ne change que l'empreinte. Seule la
/// désinstallation de l'app l'efface (ADR 0087).
class CommissioningStore {
  CommissioningStore(this._store);

  final SecureKeyValueStore _store;

  static const String _key = 'recette.mise_en_service';

  /// `null` si le téléphone n'est pas mis en service. [CommissioningStoreException] si
  /// l'entrée existe mais n'est pas lisible : elle n'est alors jamais considérée comme absente.
  Future<CommissioningRecord?> read() async {
    final String? raw = await _store.read(_key);
    if (raw == null) return null;
    try {
      final Object? json = jsonDecode(raw);
      if (json is Map<String, Object?>) {
        final Object? id = json['clientId'];
        final Object? fingerprint = json['fingerprint'];
        if (id is String && isTabletClientId(id) && fingerprint is String && _fingerprintPattern.hasMatch(fingerprint)) {
          return CommissioningRecord(clientId: id, fingerprint: fingerprint);
        }
      }
    } on FormatException {
      // Même issue que pour un contenu inattendu.
    }
    throw const CommissioningStoreException();
  }

  /// Verrouille [clientId] avec l'empreinte de la clé déjà créée. Refuse si un
  /// enregistrement existe ([CommissioningLockedException]) ou si une valeur n'a pas la forme attendue
  /// ([ArgumentError], sans reprendre la valeur).
  Future<void> lock({required String clientId, required String fingerprint}) async {
    if (!isTabletClientId(clientId) || !_fingerprintPattern.hasMatch(fingerprint)) {
      throw ArgumentError('Identifiant ou empreinte de forme invalide.');
    }
    if (await read() != null) throw const CommissioningLockedException();
    await _write(clientId, fingerprint);
  }

  /// Enregistre l'empreinte de la clé actuelle après la première connexion réussie
  /// suivant un remplacement de la clé. L'identifiant reste celui qui est verrouillé.
  Future<void> replaceFingerprint(String fingerprint) async {
    if (!_fingerprintPattern.hasMatch(fingerprint)) {
      throw ArgumentError('Empreinte de forme invalide.');
    }
    final CommissioningRecord? current = await read();
    if (current == null) throw const CommissioningStoreException();
    await _write(current.clientId, fingerprint);
  }

  Future<void> _write(String clientId, String fingerprint) => _store.write(
    _key,
    jsonEncode(<String, String>{'clientId': clientId, 'fingerprint': fingerprint}),
  );
}
