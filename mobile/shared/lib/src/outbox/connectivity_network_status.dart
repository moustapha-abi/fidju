import 'package:connectivity_plus/connectivity_plus.dart';

import 'outbox_types.dart';

/// [NetworkStatus] appuyé sur `connectivity_plus`. « En ligne » veut dire qu'une
/// interface réseau est active ; le serveur peut rester injoignable, d'où les
/// attentes croissantes du processeur.
class ConnectivityNetworkStatus implements NetworkStatus {
  ConnectivityNetworkStatus([Connectivity? connectivity]) : _connectivity = connectivity ?? Connectivity();

  final Connectivity _connectivity;

  static bool _online(List<ConnectivityResult> results) =>
      results.any((ConnectivityResult r) => r != ConnectivityResult.none);

  @override
  Future<bool> get isOnline async => _online(await _connectivity.checkConnectivity());

  @override
  Stream<bool> get onlineChanges => _connectivity.onConnectivityChanged.map(_online).distinct();
}
