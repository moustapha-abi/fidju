import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

/// Réseau présent ou non, pour « Disponible » (bloc d'état et bandeau « Hors réseau » de la
/// charte). Pas d'`autoDispose` : le réseau est celui du téléphone, et la libération d'un
/// fournisseur pendant un changement de conteneur reconstruit l'écran en pleine mise à jour.
///
/// L'écoute commence avant la première lecture : une lecture arrivée après un changement
/// signalé est ignorée, elle est plus ancienne que lui. Un état illisible ne dit rien :
/// l'écran reste en ligne, on n'annonce pas une coupure qu'on ne peut pas établir.
final StreamProvider<bool> availableOnlineProvider = StreamProvider<bool>((Ref ref) {
  final StreamController<bool> online = StreamController<bool>();
  StreamSubscription<bool>? changes;
  bool signaled = false;
  ref.onDispose(() {
    unawaited(changes?.cancel());
    unawaited(online.close());
  });
  Future<void> watch() async {
    try {
      final NetworkStatus network = ref.read(networkStatusProvider);
      changes = network.onlineChanges.listen((bool value) {
        signaled = true;
        if (!online.isClosed) online.add(value);
      }, onError: (Object _) {});
      final bool value = await network.isOnline;
      if (!signaled && !online.isClosed) online.add(value);
    } on Object {
      // Rien à afficher de plus : voir ci-dessus.
    }
  }

  unawaited(watch());
  return online.stream;
});
