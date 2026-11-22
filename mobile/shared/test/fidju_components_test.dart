import 'dart:io';
import 'dart:ui' show Tristate;

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/charter_test_app.dart';

/// Rapport de contraste WCAG 2.x entre deux couleurs opaques.
double contrast(Color a, Color b) {
  final double la = a.computeLuminance();
  final double lb = b.computeLuminance();
  return (la > lb ? la + 0.05 : lb + 0.05) / (la > lb ? lb + 0.05 : la + 0.05);
}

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
          // Le lien a une zone tactile de 48 dp (64 dp en tablette), les autres 60 (72 dp).
          final bool link = variant == FidjuButtonVariant.link;
          expect(size.height, greaterThanOrEqualTo(link ? (tablet ? 64 : 48) : (tablet ? 72 : 60)));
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
        expect(tester.getSemantics(find.byType(EditableText)).hint, contains(error));
        expect(find.text(error), findsOneWidget);
        await tester.enterText(field, 'Marché');
        expect(controller.text, 'Marché');
        expect(focus.hasFocus, isTrue);
        expect(tester.takeException(), isNull);
      });
    }
  }

  testWidgets('bouton désactivé avec raison visible et sans action', (tester) async {
    final SemanticsHandle semantics = tester.ensureSemantics();
    addTearDown(semantics.dispose);
    await tester.pumpWidget(charterTestApp(FidjuButton(
      label: 'Continuer', onPressed: null, disabledReason: 'Connexion nécessaire.',
    )));
    final TextButton button = tester.widget(find.byType(TextButton));
    expect(button.onPressed, isNull);
    expect(button.style!.backgroundColor!.resolve({WidgetState.disabled}), FidjuColors.gray200);
    expect(button.style!.foregroundColor!.resolve({WidgetState.disabled}), FidjuColors.gray600);
    expect(find.text('Connexion nécessaire.'), findsOneWidget);
    // Bouton et raison forment un seul élément pour les lecteurs d'écran : une
    // frontière de fusion dont les données réunissent libellé, raison et état.
    await tester.pump();
    final SemanticsData merged = tester.getSemantics(find.descendant(
      of: find.byType(FidjuButton), matching: find.byType(MergeSemantics),
    )).getSemanticsData();
    expect(merged.label, contains('Continuer'));
    expect(merged.label, contains('Connexion nécessaire.'));
    expect(merged.flagsCollection.isButton, isTrue);
    expect(merged.flagsCollection.isEnabled, Tristate.isFalse);
    await tester.tap(find.byType(TextButton));
    expect(tester.takeException(), isNull);
  });

  for (final FidjuLogoVariant variant in FidjuLogoVariant.values) {
    for (final Color background in [FidjuColors.white, FidjuColors.yellow, FidjuColors.black]) {
      testWidgets('logo $variant : PNG intact sur plaque blanche posée sur $background, libellé accessible', (tester) async {
        final String label = variant == FidjuLogoVariant.complete
            ? 'FIDJU. Petit prix, grand confort\u00a0!' : 'FIDJU';
        await tester.pumpWidget(charterTestApp(ColoredBox(
          color: background, child: Center(child: FidjuLogo(variant: variant, semanticLabel: label)),
        )));
        await tester.pumpAndSettle();
        final SemanticsNode node = tester.getSemantics(find.byType(FidjuLogo));
        expect(node.label, label);
        expect(node.flagsCollection.isImage, isTrue);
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
        // Le fond de la page est celui qui est testé, et la plaque reste blanche.
        expect(tester.widget<ColoredBox>(find.ancestor(
          of: find.byType(FidjuLogo), matching: find.byType(ColoredBox),
        ).first).color, background);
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

  for (final bool tablet in [false, true]) {
    testWidgets('bouton lien sans fond ni contour, zone tactile de 48 dp (64 dp en tablette), tablette=$tablet', (tester) async {
      useCharterSurface(tester, tablet: tablet);
      await tester.pumpWidget(charterTestApp(
        const ColoredBox(color: FidjuColors.yellowLight, child: Center(child: FidjuButton(
          label: 'Modifier', variant: FidjuButtonVariant.link, onPressed: _noop,
        ))), tablet: tablet,
      ));
      final TextButton button = tester.widget(find.byType(TextButton));
      final Color? background = button.style!.backgroundColor!.resolve(<WidgetState>{});
      expect(background!.a, 0);
      expect(button.style!.side!.resolve(<WidgetState>{}), BorderSide.none);
      final Size size = tester.getSize(find.byType(TextButton));
      expect(size.width, greaterThanOrEqualTo(tablet ? 64 : 48));
      expect(size.height, greaterThanOrEqualTo(tablet ? 64 : 48));
      expect(size.height, lessThan(tablet ? 72 : 60));
      final Text text = tester.widget(find.text('Modifier'));
      expect(text.style!.decoration, TextDecoration.underline);
      expect(text.style!.fontWeight, FontWeight.w600);
      expect(contrast(FidjuColors.black, FidjuColors.yellowLight), greaterThanOrEqualTo(4.5));
    });
  }

  testWidgets('champ masqué : ni correction automatique ni suggestions', (tester) async {
    await tester.pumpWidget(charterTestApp(const FidjuTextField(
      label: 'Code', icon: Icons.lock_outline, obscureText: true,
    )));
    TextField field = tester.widget(find.byType(TextField));
    expect(field.autocorrect, isFalse);
    expect(field.enableSuggestions, isFalse);
    await tester.pumpWidget(charterTestApp(const FidjuTextField(
      label: 'Repère', icon: Icons.place_outlined,
    )));
    field = tester.widget(find.byType(TextField));
    expect(field.autocorrect, isTrue);
    expect(field.enableSuggestions, isTrue);
  });

  testWidgets('contraste AA des couleurs réellement posées par les boutons', (tester) async {
    for (final FidjuButtonVariant variant in FidjuButtonVariant.values) {
      await tester.pumpWidget(charterTestApp(Center(child: FidjuButton(
        label: 'Action', variant: variant, onPressed: () {},
      ))));
      final ButtonStyle style = tester.widget<TextButton>(find.byType(TextButton)).style!;
      final Color foreground = style.foregroundColor!.resolve(<WidgetState>{})!;
      Color background = style.backgroundColor!.resolve(<WidgetState>{})!;
      if (background.a == 0) background = FidjuColors.white; // lien : fond de la page
      expect(contrast(foreground, background), greaterThanOrEqualTo(4.5), reason: '$variant');
    }
  });

  testWidgets('bandeaux : couleurs, icône jaune hors réseau, annonce aux lecteurs d’écran', (tester) async {
    bool isLiveRegion(Type type) => tester.widget<Semantics>(find.descendant(
      of: find.byType(type), matching: find.byType(Semantics),
    ).first).properties.liveRegion ?? false;
    Future<(Color, Color, Color)> colors(Widget banner) async {
      await tester.pumpWidget(charterTestApp(banner));
      final Container box = tester.widget(find.descendant(
        of: find.byType(banner.runtimeType), matching: find.byType(Container),
      ).first);
      final Color background = (box.decoration! as BoxDecoration).color!;
      final Color text = tester.widget<Text>(find.byType(Text)).style!.color!;
      final Color icon = tester.widget<Icon>(find.byType(Icon)).color!;
      return (background, text, icon);
    }
    final (Color offBackground, Color offText, Color offIcon) =
        await colors(const OfflineBanner(message: 'Hors connexion.'));
    expect(offBackground, FidjuColors.black);
    expect(offText, FidjuColors.white);
    expect(offIcon, FidjuColors.yellow);
    expect(isLiveRegion(OfflineBanner), isTrue);
    expect(find.text('Hors connexion.'), findsOneWidget);
    for (final (StatusBannerVariant variant, Color expectedBackground, Color expectedText) in [
      (StatusBannerVariant.success, FidjuColors.greenLight, FidjuColors.green),
      (StatusBannerVariant.warning, FidjuColors.yellowLight, FidjuColors.black),
      (StatusBannerVariant.error, FidjuColors.redLight, FidjuColors.red),
    ]) {
      final (Color background, Color text, Color icon) =
          await colors(StatusBanner(variant: variant, message: 'Message'));
      expect(background, expectedBackground);
      expect(text, expectedText);
      expect(icon, expectedText);
      expect(contrast(text, background), greaterThanOrEqualTo(4.5), reason: '$variant');
      expect(isLiveRegion(StatusBanner), isTrue);
    }
    await tester.pumpWidget(charterTestApp(const LoadingState(message: 'Recherche en cours…')));
    expect(isLiveRegion(LoadingState), isTrue);
    expect(find.text('Recherche en cours…'), findsOneWidget);
    expect(tester.widget<CircularProgressIndicator>(find.byType(CircularProgressIndicator)).color, FidjuColors.yellow);
    await tester.pump(const Duration(milliseconds: 100));
  });

  for (final FidjuLogoVariant variant in FidjuLogoVariant.values) {
    testWidgets('logo $variant : une largeur sous la taille minimale est relevée, même en production', (tester) async {
      await tester.pumpWidget(charterTestApp(Center(child: FidjuLogo(
        variant: variant, semanticLabel: 'FIDJU', width: 10,
      ))));
      final Image image = tester.widget(find.byType(Image));
      if (variant == FidjuLogoVariant.complete) {
        expect(image.width, greaterThanOrEqualTo(240));
      } else {
        expect(image.height, greaterThanOrEqualTo(32));
      }
    });
  }

  testWidgets('sans profil imposé, un écran de 600 dp ou plus donne les tailles « tablette »', (tester) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(800, 1000);
    addTearDown(tester.view.reset);
    await tester.pumpWidget(charterTestApp(Center(child: FidjuButton(label: 'Continuer', onPressed: () {}))));
    expect(tester.getSize(find.byType(TextButton)).height, greaterThanOrEqualTo(72));
  });

  testWidgets('profil « grand » imposé par le thème sur un écran étroit (app chauffeur)', (tester) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(360, 800);
    addTearDown(tester.view.reset);
    await tester.pumpWidget(charterTestApp(
      Center(child: FidjuButton(label: 'Continuer', onPressed: () {})), tablet: true,
    ));
    expect(tester.getSize(find.byType(TextButton)).height, greaterThanOrEqualTo(72));
    expect(FidjuTheme.light(tablet: true).extension<FidjuLayoutProfile>()!.large, isTrue);
    expect(FidjuTheme.light().extension<FidjuLayoutProfile>(), isNull);
  });

  test('la police Outfit est déclarée dans pubspec.yaml pour les graisses 400 à 800', () {
    final String pubspec = File('pubspec.yaml').readAsStringSync();
    expect(pubspec, contains('family: Outfit'));
    expect(FidjuTheme.fontFamily, 'packages/fidju_shared/Outfit');
    final Iterable<RegExpMatch> declared = RegExp(
      r'asset:\s*(fonts/Outfit-\d+\.ttf)\s*\n\s*weight:\s*(\d+)',
    ).allMatches(pubspec);
    expect(
      declared.map((RegExpMatch m) => int.parse(m.group(2)!)).toList()..sort(),
      [400, 500, 600, 700, 800],
    );
    for (final RegExpMatch match in declared) {
      expect(match.group(1), 'fonts/Outfit-${match.group(2)}.ttf');
      expect(File('${match.group(1)}').existsSync(), isTrue, reason: '${match.group(1)}');
    }
  });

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

void _noop() {}
