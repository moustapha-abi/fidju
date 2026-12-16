import 'dart:convert';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';

import 'session_tokens.dart';

/// Stockage clé-valeur sécurisé (Android Keystore, trousseau iOS).
///
/// Seule porte d'écriture des jetons : jamais `drift`, `shared_preferences` ni
/// un fichier (ADR 0014, point 4).
abstract interface class SecureKeyValueStore {
  Future<String?> read(String key);
  Future<void> write(String key, String value);
  Future<void> delete(String key);
}

/// [SecureKeyValueStore] sur `flutter_secure_storage`.
///
/// Sous iOS, les valeurs ne sont lisibles qu'après le premier déverrouillage de
/// l'appareil et ne quittent pas l'appareil (ni sauvegarde, ni iCloud).
///
/// [resetOnError] (Android) : `true` par défaut, réglage du paquet (une erreur du
/// Keystore efface le stockage). Une app qui garde dans ce stockage une clé sans
/// laquelle ses données deviennent illisibles (app chauffeur : clé de la base) passe
/// `false` : une panne passagère du Keystore lève alors une erreur au lieu d'effacer.
/// Sans effet si [storage] est fourni.
class FlutterSecureKeyValueStore implements SecureKeyValueStore {
  FlutterSecureKeyValueStore({FlutterSecureStorage? storage, this.resetOnError = true})
    : _storage = storage ?? _defaultStorage(resetOnError: resetOnError);

  static const IOSOptions _iosOptions = IOSOptions(accessibility: KeychainAccessibility.first_unlock_this_device);

  static FlutterSecureStorage _defaultStorage({required bool resetOnError}) => resetOnError
      ? const FlutterSecureStorage(iOptions: _iosOptions)
      : FlutterSecureStorage(aOptions: const AndroidOptions(resetOnError: false), iOptions: _iosOptions);

  /// Réglage demandé (sans effet si un [storage] a été fourni) : lu par les tests de configuration.
  final bool resetOnError;

  final FlutterSecureStorage _storage;

  @override
  Future<String?> read(String key) => _storage.read(key: key);

  @override
  Future<void> write(String key, String value) => _storage.write(key: key, value: value);

  @override
  Future<void> delete(String key) => _storage.delete(key: key);
}

/// Des jetons sont enregistrés mais illisibles (contenu mal formé). Distinct de
/// leur absence : la session ne peut pas être rétablie, mais les actions que le
/// chauffeur avait en file ne doivent pas être confondues avec celles d'un compte
/// disparu. Ne porte aucun contenu du stockage.
class TokenStoreUnreadable implements Exception {
  const TokenStoreUnreadable();

  @override
  String toString() => 'TokenStoreUnreadable';
}

/// Persistance des jetons de la session.
abstract interface class TokenStore {
  /// Jetons enregistrés ; `null` s'il n'y en a pas. Lève une erreur (le stockage
  /// lui-même, ou [TokenStoreUnreadable]) si des jetons sont présents mais
  /// illisibles : l'appelant ne doit pas la prendre pour une absence de session.
  Future<SessionTokens?> read();

  /// Remplace les jetons enregistrés et retient leur utilisateur comme dernier
  /// utilisateur connu.
  Future<void> write(SessionTokens tokens);

  /// Efface les jetons. Le dernier utilisateur connu est conservé : il permet de
  /// détecter, à la connexion suivante, un changement de compte.
  Future<void> clear();

  /// Identifiant du dernier utilisateur connecté sur cet appareil.
  Future<String?> readLastUserId();

  /// Oublie le dernier utilisateur connu (la file locale vient d'être purgée).
  Future<void> clearLastUserId();
}

/// [TokenStore] dans le stockage sécurisé : une entrée pour les jetons, une pour
/// le dernier utilisateur connu. Aucune autre écriture.
class SecureTokenStore implements TokenStore {
  SecureTokenStore(this._storage);

  static const String tokensKey = 'fidju.session.tokens';
  static const String lastUserKey = 'fidju.session.last_user';

  final SecureKeyValueStore _storage;

  @override
  Future<SessionTokens?> read() async {
    final String? raw = await _storage.read(tokensKey);
    if (raw == null) return null;
    final SessionTokens? tokens;
    try {
      tokens = SessionTokens.tryFromJson(jsonDecode(raw));
    } on FormatException {
      throw const TokenStoreUnreadable();
    }
    if (tokens == null) throw const TokenStoreUnreadable();
    return tokens;
  }

  @override
  Future<void> write(SessionTokens tokens) async {
    await _storage.write(tokensKey, jsonEncode(tokens.toJson()));
    await _storage.write(lastUserKey, tokens.userId);
  }

  @override
  Future<void> clear() => _storage.delete(tokensKey);

  @override
  Future<String?> readLastUserId() => _storage.read(lastUserKey);

  @override
  Future<void> clearLastUserId() => _storage.delete(lastUserKey);
}
