import 'dart:io';

import 'package:flutter/services.dart';

/// Canal de plateforme de l'exclusion des sauvegardes iOS. Côté iOS, le gestionnaire est
/// dans `ios/Runner/AppDelegate.swift` (mobile/scripts/appliquer-reglages-plateforme.sh).
const String backupChannelName = 'sn.fidju.passager/backup';

/// L'exclusion d'un fichier ou d'un dossier de la sauvegarde n'a pas pu être posée. Aucun
/// chemin ni message d'origine n'est repris.
class BackupExclusionException implements Exception {
  const BackupExclusionException();

  @override
  String toString() => 'BackupExclusionException()';
}

/// Demande à la plateforme d'exclure un chemin des sauvegardes.
abstract class BackupExclusion {
  /// Vrai si [path] est maintenant exclu, faux s'il n'existe pas (rien à exclure). Lève
  /// [BackupExclusionException] si la plateforme refuse ou échoue.
  Future<bool> exclude(String path);
}

/// iOS : `NSURLIsExcludedFromBackupKey` posé par le canal [backupChannelName]. Android :
/// rien à faire ici, les règles `dataExtractionRules` et `fullBackupContent` du manifeste
/// excluent déjà tout (test/data/local/backup_rules_test.dart).
class PlatformBackupExclusion implements BackupExclusion {
  PlatformBackupExclusion({MethodChannel? channel, bool? isIOS})
    : _channel = channel ?? const MethodChannel(backupChannelName),
      _isIOS = isIOS ?? Platform.isIOS;

  final MethodChannel _channel;
  final bool _isIOS;

  @override
  Future<bool> exclude(String path) async {
    if (!_isIOS) {
      return true;
    }
    try {
      return await _channel.invokeMethod<bool>('excludeFromBackup', <String, Object>{'path': path}) ?? false;
    } on PlatformException {
      throw const BackupExclusionException();
    } on MissingPluginException {
      throw const BackupExclusionException();
    }
  }
}
