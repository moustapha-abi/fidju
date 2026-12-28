import 'package:flutter/services.dart';

import '../auth/keystore_client_assertion_signer.dart';

/// Lecture de la clé publique de ce téléphone (Android Keystore). Remplaçable en test.
abstract interface class TabletKeySource {
  /// La clé du téléphone ; le Keystore la crée si elle manque (c'est le cas à la
  /// mise en service). [TabletKeyException] si elle est inutilisable.
  Future<TabletPublicKey> read();
}

/// [TabletKeySource] sur le canal de `TabletKeyChannel.kt`, le même que celui du
/// signataire de l'assertion : une seule clé, un seul alias.
class KeystoreTabletKeySource implements TabletKeySource {
  const KeystoreTabletKeySource([this.channel = tabletKeyChannel]);

  final MethodChannel channel;

  @override
  Future<TabletPublicKey> read() => readTabletPublicKey(channel);
}
