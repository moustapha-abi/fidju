import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/semantics.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/charter_test_app.dart';

void main() {
  setUpAll(loadCharterFonts);

  test('les PNG et la licence sont des copies exactes des sources', () {
    for (final String name in ['complet', 'sans-slogan', 'icone']) {
      expect(
        File('assets/logo/logo-fidju-$name.png').readAsBytesSync(),
        File('../../docs/design/logo/logo-fidju-$name.png').readAsBytesSync(),
      );
    }
    expect(File('fonts/OFL.txt').readAsBytesSync(), File('../../site/fonts/OFL.txt').readAsBytesSync());
  });

  for (final bool tablet in [false, true]) {
    for (final double scale in [1.0, 1.3]) {
      testWidgets('actions sans troncature, tablette=$tablet, échelle=$scale', (tester) async {
        useCharterSurface(tester, tablet: tablet);
        int presses = 0;
        final SemanticsHandle handle = tester.ensureSemantics();
        addTearDown(handle.dispose);
        for (final FidjuButtonVariant variant in FidjuButtonVariant.values) {
          const String label = 'Confirmer cette action et continuer avec les informations affichées';
          await tester.pumpWidget(charterTestApp(
            Center(child: SizedBox(width: tablet ? 300 : 250, child: FidjuButton(
              label: label, variant: variant, icon: Icons.check, onPressed: () => presses++,
            ))), tablet: tablet, scale: scale,
          ));
          await tester.pump();
          expect(tester.takeException(), isNull);
          final Finder button = find.byType(TextButton);
          final Size size = tester.getSize(button);
          expect(size.width, greaterThanOrEqualTo(tablet ? 64 : 48));
          expect(size.height, greaterThanOrEqualTo(tablet ? 72 : 60));
          final Text text = tester.widget(find.text(label));
          expect(text.maxLines, isNull);
          expect(text.overflow, isNull);
          final Rect bounds = tester.getRect(find.text(label));
          final Rect buttonBounds = tester.getRect(button);
          expect(buttonBounds.contains(bounds.topLeft), isTrue);
          expect(buttonBounds.contains(bounds.bottomRight), isTrue);
          expect(tester.getSemantics(button).label, contains(label));
          await tester.tap(button);
        }
        expect(presses, FidjuButtonVariant.values.length);
      });

      testWidgets('champ tactile, libellé et erreur, tablette=$tablet, échelle=$scale', (tester) async {
        useCharterSurface(tester, tablet: tablet);
        final TextEditingController controller = TextEditingController();
        addTearDown(controller.dispose);
        final FocusNode focus = FocusNode();
        addTearDown(focus.dispose);
        final SemanticsHandle handle = tester.ensureSemantics();
        addTearDown(handle.dispose);
        const String label = 'Indiquez votre repère de départ';
        const String error = 'Ce repère est introuvable. Choisissez un autre lieu de départ.';
        await tester.pumpWidget(charterTestApp(
          Padding(padding: const EdgeInsets.all(20), child: FidjuTextField(
            label: label, icon: Icons.place_outlined, controller: controller,
            focusNode: focus, errorText: error,
          )), tablet: tablet, scale: scale,
        ));
        await tester.pump();
        final Finder field = find.byType(TextField);
        expect(tester.getSize(field).height, greaterThanOrEqualTo(tablet ? 64 : 56));
        expect(tester.getSize(field).width, greaterThanOrEqualTo(tablet ? 64 : 48));
        final InputDecoration decoration = tester.widget<TextField>(field).decoration!;
        expect((decoration.enabledBorder! as OutlineInputBorder).borderSide.color, FidjuColors.red);
        expect((decoration.focusedBorder! as OutlineInputBorder).borderSide.color, FidjuColors.red);
        expect(tester.getRect(find.text(label)).bottom, lessThan(tester.getRect(field).top));
        expect(tester.getSemantics(find.byType(EditableText)).label, contains(label));
        expect(find.text(error), findsOneWidget);
        await tester.enterText(field, 'Marché');
        expect(controller.text, 'Marché');
        expect(focus.hasFocus, isTrue);
        expect(tester.takeException(), isNull);
      });
    }
  }

  testWidgets('bouton désactivé avec raison visible et sans action', (tester) async {
    final SemanticsHandle handle = tester.ensureSemantics();
    addTearDown(handle.dispose);
    await tester.pumpWidget(charterTestApp(FidjuButton(
      label: 'Continuer', onPressed: null, disabledReason: 'Connexion nécessaire.',
    )));
    final TextButton button = tester.widget(find.byType(TextButton));
    expect(button.onPressed, isNull);
    expect(button.style!.backgroundColor!.resolve({WidgetState.disabled}), FidjuColors.gray200);
    expect(button.style!.foregroundColor!.resolve({WidgetState.disabled}), FidjuColors.gray600);
    expect(find.text('Connexion nécessaire.'), findsOneWidget);
    expect(tester.getSemantics(find.byType(TextButton)).hasFlag(SemanticsFlag.isEnabled), isFalse);
    await tester.tap(find.byType(TextButton));
    expect(tester.takeException(), isNull);
  });

  for (final FidjuLogoVariant variant in FidjuLogoVariant.values) {
    for (final Color background in [FidjuColors.white, FidjuColors.yellow, FidjuColors.black]) {
      testWidgets('logo $variant intact, protégé sur $background et accessible', (tester) async {
        final SemanticsHandle handle = tester.ensureSemantics();
        addTearDown(handle.dispose);
        final String label = variant == FidjuLogoVariant.complete
            ? 'FIDJU. Petit prix, grand confort\u00a0!' : 'FIDJU';
        await tester.pumpWidget(charterTestApp(ColoredBox(
          color: background, child: Center(child: FidjuLogo(variant: variant, semanticLabel: label)),
        )));
        await tester.pumpAndSettle();
        final SemanticsNode node = tester.getSemantics(find.byType(FidjuLogo));
        expect(node.label, label);
        expect(node.hasFlag(SemanticsFlag.isImage), isTrue);
        final Image image = tester.widget(find.byType(Image));
        expect(image.color, isNull);
        expect(image.fit, BoxFit.contain);
        final double ratio = switch (variant) {
          FidjuLogoVariant.complete => 1044 / 374,
          FidjuLogoVariant.wordmark => 1026 / 247,
          FidjuLogoVariant.icon => 1,
        };
        expect(image.width! / image.height!, closeTo(ratio, 0.0001));
        if (variant == FidjuLogoVariant.complete) {
          expect(image.width, greaterThanOrEqualTo(240));
        } else {
          expect(image.height, greaterThanOrEqualTo(32));
        }
        final Container plate = tester.widget(find.descendant(of: find.byType(FidjuLogo), matching: find.byType(Container)));
        final BoxDecoration decoration = plate.decoration! as BoxDecoration;
        expect(decoration.color, FidjuColors.white);
        expect(decoration.boxShadow, isNull);
        expect(decoration.border, isNull);
        expect(decoration.borderRadius, BorderRadius.circular(variant == FidjuLogoVariant.complete ? 24 : 14));
        final double protection = variant == FidjuLogoVariant.complete
            ? image.width! * 247 / 1044 / 4 : image.height! / 4;
        expect(plate.padding, EdgeInsets.all(protection));
        expect(tester.takeException(), isNull);
      });
    }
  }

  testWidgets('le thème applique Outfit et le repli à toutes les graisses', (tester) async {
    const List<FontWeight> weights = [FontWeight.w400, FontWeight.w500, FontWeight.w600, FontWeight.w700, FontWeight.w800];
    await tester.pumpWidget(charterTestApp(Column(children: [
      for (final FontWeight weight in weights) Text('ë ñ à é ó ŋ', style: TextStyle(fontWeight: weight)),
    ])));
    final Iterable<RenderParagraph> paragraphs = tester.renderObjectList<RenderParagraph>(find.byType(RichText));
    for (final RenderParagraph paragraph in paragraphs) {
      expect(paragraph.text.style!.fontFamily, 'packages/fidju_shared/Outfit');
      expect(paragraph.text.style!.fontFamilyFallback, ['Roboto', 'sans-serif']);
      expect(weights, contains(paragraph.text.style!.fontWeight));
    }
    expect(paragraphs.length, 5);
    expect(tester.takeException(), isNull);
  });
}
