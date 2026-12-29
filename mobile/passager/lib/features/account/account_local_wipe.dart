import 'package:flutter_riverpod/flutter_riverpod.dart';

/// Efface de l'appareil ce qui reste du compte [userId] après la fin de sa session, en plus des
/// jetons (L1-ACC-03). `passengerOutboxOverrides` y branche la file locale ; sans base ouverte, il
/// n'y a rien d'autre à effacer.
final Provider<Future<void> Function(String userId)> accountLocalWipeProvider =
    Provider<Future<void> Function(String userId)>((Ref ref) => (String userId) async {});
