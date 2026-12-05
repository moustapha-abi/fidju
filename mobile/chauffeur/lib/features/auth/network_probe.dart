import 'dart:io';

/// Détection du réseau avant de charger la page de connexion (ADR 0055, règle 4 i).
abstract interface class NetworkProbe {
  /// Vrai si [host] est joignable (résolution du nom).
  Future<bool> canReach(String host);
}

/// Résolution du nom de Keycloak : sans réseau, elle échoue ou dépasse le délai.
class DnsNetworkProbe implements NetworkProbe {
  const DnsNetworkProbe({required this.timeout});

  final Duration timeout;

  @override
  Future<bool> canReach(String host) async {
    try {
      final List<InternetAddress> addresses = await InternetAddress.lookup(host).timeout(timeout);
      return addresses.isNotEmpty;
    } on Exception {
      return false;
    }
  }
}
