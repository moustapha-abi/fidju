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

  @override
  Future<void> setSecure({required bool secure}) async {
    try {
      await _channel.invokeMethod<void>('setSecure', secure);
    } on MissingPluginException {
      // Hors Android (tests, bureau) : rien à protéger.
    }
  }
}
