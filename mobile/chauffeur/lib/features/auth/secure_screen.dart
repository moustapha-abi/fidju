import 'package:flutter/services.dart';

/// Protège l'écran contre les captures et l'enregistrement (`FLAG_SECURE`).
abstract interface class SecureScreen {
  Future<void> setSecure({required bool secure});
}

/// Réalisation Android : `MainActivity` pose ou retire `FLAG_SECURE` (voir
/// `mobile/scripts/appliquer-reglages-plateforme.sh`).
class MethodChannelSecureScreen implements SecureScreen {
  const MethodChannelSecureScreen();

  static const MethodChannel _channel = MethodChannel('sn.fidju.chauffeur/secure_screen');

  /// Nombre d'écrans qui demandent la protection. Le drapeau n'est retiré que
  /// quand le dernier se ferme : un nouvel écran de connexion construit avant la
  /// destruction de l'ancien ne reste pas sans protection.
  static int _holders = 0;

  @override
  Future<void> setSecure({required bool secure}) async {
    if (secure) {
      _holders++;
      if (_holders > 1) return;
    } else {
      if (_holders == 0) return;
      _holders--;
      if (_holders > 0) return;
    }
    try {
      await _channel.invokeMethod<void>('setSecure', _holders > 0);
    } on MissingPluginException {
      // Hors Android (tests, bureau) : rien à protéger.
    }
  }
}
