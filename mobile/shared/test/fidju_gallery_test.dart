import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/charter_test_app.dart';
import 'support/component_gallery.dart';

void main() {
  // Cette galerie contrôle l'absence de débordement de mise en page. L'absence de
  // troncature des libellés d'action est vérifiée dans fidju_components_test.dart
  // (aucun maxLines, texte contenu dans le bouton à 100 % et 130 %).
  setUpAll(loadCharterFonts);
  for (final bool tablet in [false, true]) {
    for (final double scale in [1.0, 1.3]) {
      for (final GallerySection section in GallerySection.values) {
        final String name = '${tablet ? 'chauffeur' : 'passager'}-${section.name}-${(scale * 100).round()}';
        testWidgets('galerie $name sans débordement', (tester) async {
          useCharterSurface(tester, tablet: tablet);
          await tester.pumpWidget(charterTestApp(
            RepaintBoundary(key: const ValueKey('capture'), child: ComponentGallery(section: section)),
            tablet: tablet, scale: scale,
          ));
          // Le décodage d'image est asynchrone : sans préchargement hors horloge
          // simulée, la capture montrerait des plaques de logo vides.
          await tester.runAsync(() async {
            final BuildContext context = tester.element(find.byKey(const ValueKey('capture')));
            for (final String file in ['complet', 'icone', 'sans-slogan']) {
              await precacheImage(
                AssetImage('assets/logo/logo-fidju-$file.png', package: 'fidju_shared'),
                context,
              );
            }
          });
          await tester.pump();
          // L'anneau est animé : ne pas attendre la fin de toutes les animations.
          await tester.pump(const Duration(milliseconds: 300));
          expect(tester.takeException(), isNull);
          if (const bool.fromEnvironment('FIDJU_CAPTURE')) {
            await expectLater(
              find.byKey(const ValueKey('capture')),
              matchesGoldenFile('../../../docs/design/captures/2026-11-22-mobile-socle-charte/$name.png'),
            );
          }
        });
      }
    }
  }
}
