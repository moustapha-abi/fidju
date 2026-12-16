import 'dart:async';
import 'dart:typed_data';

import 'package:chauffeur/features/auth/keystore_client_assertion_signer.dart';
import 'package:chauffeur/features/commissioning/commissioning_controller.dart';
import 'package:chauffeur/features/commissioning/commissioning_store.dart';
import 'package:chauffeur/features/commissioning/recette_build.dart';
import 'package:chauffeur/features/commissioning/tablet_key_source.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart' show addTearDown;

/// Valeurs fictives : aucun identifiant, aucune clé ni aucune adresse d'un appareil réel.
const String fakeClientId = 'fidju-tablette-00000000-0000-4000-8000-00000000de01';
const String otherFakeClientId = 'fidju-tablette-00000000-0000-4000-8000-00000000de02';

/// Clé publique P-256 factice : préfixe SubjectPublicKeyInfo réel, point rempli d'un octet.
/// [fill] distingue deux clés (clé d'origine, clé recréée).
Uint8List fakeKeyDer(int fill) => Uint8List.fromList(<int>[
  0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2a, 0x86, 0x48, 0xce, 0x3d, 0x02, 0x01, //
  0x06, 0x08, 0x2a, 0x86, 0x48, 0xce, 0x3d, 0x03, 0x01, 0x07, 0x03, 0x42, 0x00, 0x04,
  ...List<int>.filled(64, fill),
]);

TabletPublicKey fakeKey(int fill) => TabletPublicKey.fromDer(fakeKeyDer(fill));

/// Stockage sécurisé en mémoire.
class MemorySecureStore implements SecureKeyValueStore {
  final Map<String, String> values = <String, String>{};

  /// Compte des écritures, pour vérifier qu'un refus n'écrit rien.
  int writes = 0;
  bool failWrites = false;
  bool failReads = false;

  @override
  Future<String?> read(String key) async {
    if (failReads) throw StateError('lecture impossible');
    return values[key];
  }

  @override
  Future<void> write(String key, String value) async {
    if (failWrites) throw StateError('écriture impossible');
    writes++;
    values[key] = value;
  }

  @override
  Future<void> delete(String key) async => values.remove(key);
}

/// Clé du Keystore simulée : [current] est la clé rendue ; [failing] simule un Keystore en panne.
class FakeKeySource implements TabletKeySource {
  FakeKeySource(this.current);

  TabletPublicKey current;
  bool failing = false;
  int reads = 0;

  /// Retient la lecture tant qu'il n'est pas terminé (écran de préparation de la clé).
  Completer<void>? gate;

  @override
  Future<TabletPublicKey> read() async {
    reads++;
    await gate?.future;
    if (failing) throw const TabletKeyException();
    return current;
  }
}

/// Configuration de compilation de recette fictive.
final RecetteBuildConfig fakeBuildConfig = RecetteBuildConfig.parse(
  origin: 'https://keycloak.exemple.test',
  redirectUri: 'sn.fidju.chauffeur:/retour-test',
);

/// Surcharges de l'écran de la clé (route et porte de la recette) : même stockage et même clé
/// que ceux de la mise en service sous test.
List<Override> commissioningOverrides(MemorySecureStore store, FakeKeySource keys, {bool recette = true}) => <Override>[
  commissioningStoreProvider.overrideWithValue(CommissioningStore(store)),
  tabletKeySourceProvider.overrideWithValue(keys),
  recetteModeProvider.overrideWithValue(recette),
];

CommissioningController newController(MemorySecureStore store, FakeKeySource keys) => CommissioningController(
  store: CommissioningStore(store),
  keys: keys,
  buildConfig: fakeBuildConfig,
);

/// Contrôleur déjà démarré : la lecture de départ est terminée.
Future<CommissioningController> startedController(MemorySecureStore store, FakeKeySource keys) async {
  final CommissioningController controller = newController(store, keys);
  addTearDown(controller.dispose);
  await controller.start();
  return controller;
}
