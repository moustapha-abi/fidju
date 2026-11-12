import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/charter_test_app.dart';
import 'support/component_gallery.dart';

void main() {
  setUpAll(loadCharterFonts);
  for (final bool tablet in [false, true]) {
    for (final double scale in [1.0, 1.3]) {
      for (final GallerySection section in GallerySection.values) {
        final String name = '${tablet ? 'tablette' : 'telephone'}-${section.name}-${(scale * 100).round()}';
        testWidgets('galerie $name sans débordement ni texte tronqué', (tester) async {
          useCharterSurface(tester, tablet: tablet);
          await tester.pumpWidget(charterTestApp(
            RepaintBoundary(key: const ValueKey('capture'), child: ComponentGallery(section: section)),
            tablet: tablet, scale: scale,
          ));
          // L'anneau est animé : ne pas attendre la fin de toutes les animations.
          await tester.pump(const Duration(milliseconds: 300));
          expect(tester.takeException(), isNull);
          for (final RenderParagraph paragraph in tester.renderObjectList<RenderParagraph>(find.byType(RichText))) {
            expect(paragraph.didExceedMaxLines, isFalse);
          }
          if (const bool.fromEnvironment('FIDJU_CAPTURE')) {
            await expectLater(
              find.byKey(const ValueKey('capture')),
              matchesGoldenFile('../../../docs/design/captures/2026-11-12-mobile-socle-charte/$name.png'),
            );
          }
        });
      }
    }
  }
}
