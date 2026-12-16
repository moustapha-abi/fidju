import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

/// Stockage sécurisé du téléphone chauffeur : clé des bases locales ET jetons de la session
/// (même stockage, Android Keystore).
///
/// `resetOnError: false` : par défaut `flutter_secure_storage` efface tout le stockage quand
/// le Keystore répond par une erreur, ce qui détruirait la clé de la base chiffrée sur une
/// simple panne passagère et rendrait illisibles les actions pas encore envoyées. Ici l'erreur
/// remonte : la clé n'est pas lue (écran « Réessayer » au démarrage) ou les jetons ne sont pas
/// lus (le chauffeur se reconnecte), et rien n'est effacé.
SecureKeyValueStore createChauffeurSecureStore() => FlutterSecureKeyValueStore(resetOnError: false);

/// Stockage sécurisé de l'app chauffeur, remplaçable en test. Lu par `tokenStoreProvider`
/// (voir `chauffeurAppOverrides`) ; la clé de la base le lit par `openLocalDatabases`.
final Provider<SecureKeyValueStore> chauffeurSecureStoreProvider = Provider<SecureKeyValueStore>(
  (Ref ref) => createChauffeurSecureStore(),
);
