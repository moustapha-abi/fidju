import 'dart:async';

import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'open_shift.dart';

/// Empêche la mise en veille de l'écran (`FLAG_KEEP_SCREEN_ON`).
abstract interface class KeepScreenOn {
  Future<void> setKeepScreenOn({required bool on});
}

/// Réalisation Android : `MainActivity` pose ou retire le drapeau (voir
/// `mobile/scripts/appliquer-reglages-plateforme.sh`). Aucune permission ni paquet.
class MethodChannelKeepScreenOn implements KeepScreenOn {
  const MethodChannelKeepScreenOn();

  static const MethodChannel _channel = MethodChannel('sn.fidju.chauffeur/keep_screen_on');

  @override
  Future<void> setKeepScreenOn({required bool on}) async {
    try {
      await _channel.invokeMethod<void>('setKeepScreenOn', on);
    } on MissingPluginException {
      // Hors Android (tests, bureau) : rien à garder allumé.
    }
  }
}

/// Accès à l'écran du téléphone. Remplaçable en test.
final Provider<KeepScreenOn> keepScreenOnProvider = Provider<KeepScreenOn>(
  (Ref ref) => const MethodChannelKeepScreenOn(),
);

/// Garde l'écran allumé tant qu'un service est ouvert (L1-TRK-01) : en veille, la mesure
/// des positions, faite au premier plan, s'arrêterait et une course attribuée pourrait
/// passer inaperçue. Hors service, l'écran suit de nouveau le réglage du téléphone.
///
/// Placé à la racine de l'app (`main.dart`), hors des écrans : la demande ne dépend pas
/// de l'écran affiché, ni du réglage des positions. Un service déjà ouvert au redémarrage
/// est repris dès que le cœur l'a rendu.
class KeepScreenOnHost extends ConsumerStatefulWidget {
  const KeepScreenOnHost({super.key, required this.child});

  final Widget child;

  @override
  ConsumerState<KeepScreenOnHost> createState() => _KeepScreenOnHostState();
}

class _KeepScreenOnHostState extends ConsumerState<KeepScreenOnHost> {
  /// Gardé pour le retrait à la destruction, où `ref` n'est plus lisible.
  KeepScreenOn? _screen;

  /// Dernière demande faite au téléphone ; au démarrage, rien n'est demandé.
  bool _on = false;

  @override
  Widget build(BuildContext context) {
    final KeepScreenOn screen = ref.watch(keepScreenOnProvider);
    _screen = screen;
    final bool on = ref.watch(openShiftIdProvider) != null;
    if (on != _on) {
      _on = on;
      unawaited(screen.setKeepScreenOn(on: on));
    }
    return widget.child;
  }

  @override
  void dispose() {
    if (_on) unawaited(_screen?.setKeepScreenOn(on: false));
    super.dispose();
  }
}
