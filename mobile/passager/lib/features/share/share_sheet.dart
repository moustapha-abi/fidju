import 'dart:ui' show Rect;

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:share_plus/share_plus.dart';

/// Feuille de partage du téléphone (composant du système, Android et iOS). Remplaçable en test
/// ([shareSheetProvider]).
abstract interface class ShareSheet {
  /// Propose [text] aux applications du téléphone. Le retour ne dit pas si un message est parti.
  /// [origin] : zone du bouton touché, exigée par iOS sur tablette.
  Future<void> shareText(String text, {Rect? origin});
}

class SystemShareSheet implements ShareSheet {
  const SystemShareSheet();

  @override
  Future<void> shareText(String text, {Rect? origin}) async {
    await SharePlus.instance.share(ShareParams(text: text, sharePositionOrigin: origin));
  }
}

final Provider<ShareSheet> shareSheetProvider = Provider<ShareSheet>(
  (Ref ref) => const SystemShareSheet(),
);
