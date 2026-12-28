import 'dart:async';

import 'package:chauffeur/features/report/report_controller.dart';
import 'package:chauffeur/features/report/report_gateway.dart';
import 'package:chauffeur/features/report/report_screen.dart';
import 'package:chauffeur/features/report/report_state.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/widgets/service_scaffold.dart' show HintedScroll;
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show loadFonts;
import 'report_fakes.dart';

void main() {
  final AppLocalizations fr = frTexts();

  late FakeReportGateway gateway;

  // Police Outfit chargée, comme dans les captures : sans elle, le texte de test (Ahem) est
  // bien plus large que le vrai et les mesures de hauteur ne correspondent pas à l'écran.
  setUpAll(loadFonts);

  setUp(() => gateway = FakeReportGateway());

  Finder button(String label) => find.widgetWithText(RideButton, label);
  Finder field() => find.byType(TextField);

  bool isActive(WidgetTester tester, String label) =>
      tester.widget<RideButton>(button(label)).onPressed != null;

  /// Le bouton est entièrement dans l'écran de 360 × 800, sans défilement.
  void expectVisibleWithoutScrolling(WidgetTester tester, Finder finder, {double minHeight = 48}) {
    final Rect rect = tester.getRect(finder);
    expect(rect.top, greaterThanOrEqualTo(0));
    expect(rect.bottom, lessThanOrEqualTo(800));
    expect(rect.left, greaterThanOrEqualTo(0));
    expect(rect.right, lessThanOrEqualTo(360));
    expect(rect.height, greaterThanOrEqualTo(minHeight));
  }

  ScrollableState bodyScroller(WidgetTester tester) => tester.state<ScrollableState>(
    find.descendant(of: find.byType(HintedScroll), matching: find.byType(Scrollable)).first,
  );

  Future<void> type(WidgetTester tester, String text) async {
    await tester.enterText(field(), text);
    await tester.pump();
  }

  Future<void> tapSend(WidgetTester tester) async {
    await tester.tap(button(fr.reportSend));
    await tester.pumpAndSettle();
  }

  group('écran de saisie', () {
    testWidgets('« Course payée » : statut, repère, titre, libellé, aide, champ et compteur', (tester) async {
      await pumpReport(tester, gateway);

      expect(find.byType(ReportScreen), findsOneWidget);
      expect(find.text(fr.rideStatusPaid), findsOneWidget);
      expect(find.text(fr.ridePickupTitle), findsOneWidget);
      expect(find.text(demoPickup), findsOneWidget);
      expect(find.text(fr.reportTitle), findsOneWidget);
      expect(find.text(fr.reportFieldLabel), findsOneWidget);
      expect(find.text(fr.reportHelp), findsOneWidget);
      expect(find.text(fr.reportPlaceholder), findsOneWidget);
      expect(find.text(fr.reportCounter(0)), findsOneWidget);
      expect(find.text('0 / 2 000 caractères'), findsOneWidget);
      expect(find.text(fr.reportEmpty), findsOneWidget);
      expect(find.text(fr.reportOfflineReason), findsNothing);
      expect(gateway.calls, isEmpty);
    });

    testWidgets('textes de la maquette, mot pour mot', (tester) async {
      expect(fr.reportEntry, 'Signaler le passager');
      expect(fr.reportTitle, 'Signaler un passager');
      expect(fr.reportFieldLabel, 'Ce qui s’est passé');
      expect(fr.reportHelp, 'Décrivez les faits. N’écrivez ni numéro de téléphone, ni détail de santé.');
      expect(fr.reportEmpty, 'Écrivez votre signalement pour pouvoir l’envoyer.');
      expect(fr.reportReady, 'FIDJU recevra votre signalement.');
      expect(fr.reportSend, 'Envoyer le signalement');
      expect(fr.reportSendBusy, 'Envoi en cours…');
      expect(fr.reportSendingText, 'Envoi du signalement en cours. Patientez un instant.');
      expect(fr.reportBack, 'Revenir à la course');
      expect(fr.reportDone, 'Signalement enregistré. FIDJU l’a reçu.');
      expect(fr.reportStatusCancelled, 'Annulée');
      expect(fr.reportNotReportableTitle, 'Signalement impossible');
      expect(fr.reportForbiddenTitle, 'Signalement refusé');
      expect(fr.reportNotFoundTitle, 'Course introuvable');
      expect(fr.reportDeclinedNext, 'Rien n’a été envoyé.');
      expect(
        fr.reportOfflineReason,
        'Pas de réseau : le signalement ne peut pas partir pour le moment. '
        'Il n’est pas gardé sur le téléphone.',
      );
    });

    testWidgets('après l\'annulation : pastille « Annulée », jamais « Payée »', (tester) async {
      await pumpReport(tester, gateway, origin: ReportOrigin.cancelled);

      expect(find.text(fr.reportStatusCancelled), findsOneWidget);
      expect(find.text(fr.rideStatusPaid), findsNothing);
      expect(find.text(fr.reportTitle), findsOneWidget);
    });

    testWidgets('repère de prise en charge inconnu : aucun texte inventé', (tester) async {
      await pumpReport(tester, gateway, pickupLabel: null);

      expect(find.text(fr.ridePickupTitle), findsNothing);
      expect(find.text(fr.ridePickupUnknown), findsNothing);
    });

    testWidgets('aucune identité du passager, aucune note de 1 à 5', (tester) async {
      await pumpReport(tester, gateway);
      await type(tester, demoReportText);

      expect(find.textContaining('Awa'), findsNothing);
      expect(find.textContaining('Passager :'), findsNothing);
      expect(find.byIcon(Icons.star), findsNothing);
      expect(find.byIcon(Icons.star_border), findsNothing);
      expect(find.textContaining('Noter'), findsNothing);
      expect(find.textContaining('note'), findsNothing);
    });

    testWidgets('texte vide : « Envoyer » est inactif, « Revenir » est actif', (tester) async {
      await pumpReport(tester, gateway);

      expect(isActive(tester, fr.reportSend), isFalse);
      expect(isActive(tester, fr.reportBack), isTrue);
      await tester.tap(button(fr.reportSend));
      await tester.pumpAndSettle();
      expect(gateway.calls, isEmpty);
      expect(find.byType(ReportScreen), findsOneWidget);
    });

    testWidgets('texte saisi : le bouton devient actif, le compteur suit, le texte le dit', (tester) async {
      await pumpReport(tester, gateway);

      await type(tester, demoReportText);

      expect(isActive(tester, fr.reportSend), isTrue);
      expect(find.text(fr.reportCounter(demoReportText.length)), findsOneWidget);
      expect(find.text(fr.reportReady), findsOneWidget);
      expect(find.text(fr.reportEmpty), findsNothing);
    });

    testWidgets('texte fait seulement d\'espaces : bouton inactif, comme vide', (tester) async {
      await pumpReport(tester, gateway);

      await type(tester, '     ');

      expect(isActive(tester, fr.reportSend), isFalse);
      expect(find.text(fr.reportEmpty), findsOneWidget);
      expect(find.text(fr.reportCounter(5)), findsOneWidget);
    });

    testWidgets('texte effacé : le bouton redevient inactif', (tester) async {
      await pumpReport(tester, gateway);
      await type(tester, demoReportText);

      await type(tester, '');

      expect(isActive(tester, fr.reportSend), isFalse);
      expect(find.text(fr.reportEmpty), findsOneWidget);
    });

    testWidgets('2 000 caractères au plus : un texte collé plus long est coupé', (tester) async {
      await pumpReport(tester, gateway);

      await type(tester, 'a' * 2100);

      expect(find.text(fr.reportCounter(2000)), findsOneWidget);
      expect(tester.widget<TextField>(field()).controller!.text.length, 2000);
    });

    testWidgets('le compteur compte les caractères, pas les unités UTF-16 : un émoji vaut 1', (tester) async {
      await pumpReport(tester, gateway);

      await type(tester, '😀😀');

      expect(find.text(fr.reportCounter(2)), findsOneWidget);
      expect(isActive(tester, fr.reportSend), isTrue);
    });

    testWidgets('le clavier n\'apprend, ne corrige ni ne suggère le texte', (tester) async {
      await pumpReport(tester, gateway);

      final TextField input = tester.widget<TextField>(field());

      expect(input.enableIMEPersonalizedLearning, isFalse);
      expect(input.enableSuggestions, isFalse);
      expect(input.autocorrect, isFalse);
      expect(input.maxLength, isNull, reason: 'la limite passe par le compteur et le formateur');
    });

    testWidgets('la ligne d\'aide est permanente : elle ne disparaît pas à la saisie', (tester) async {
      await pumpReport(tester, gateway);
      expect(find.text(fr.reportHelp), findsOneWidget);

      await type(tester, demoReportText);

      expect(find.text(fr.reportHelp), findsOneWidget);
    });

    testWidgets('le champ porte un libellé et une aide accessibles', (tester) async {
      final SemanticsHandle handle = tester.ensureSemantics();
      await pumpReport(tester, gateway);

      expect(find.bySemanticsLabel(fr.reportFieldLabel), findsWidgets);
      handle.dispose();
    });
  });

  group('boutons : tailles et visibilité à 360 × 800 dp', () {
    testWidgets('texte à 100 % : les deux boutons restent visibles sans défiler', (tester) async {
      await pumpReport(tester, gateway);
      await type(tester, demoReportText);

      expectVisibleWithoutScrolling(tester, button(fr.reportSend), minHeight: 72);
      expectVisibleWithoutScrolling(tester, button(fr.reportBack), minHeight: 64);
      expect(tester.takeException(), isNull);
    });

    testWidgets('« Envoyer » est jaune, jamais rouge, à 72 dp ; « Revenir » fait 64 dp', (tester) async {
      await pumpReport(tester, gateway);
      await type(tester, demoReportText);

      final TextButton send = tester.widget<TextButton>(
        find.descendant(of: button(fr.reportSend), matching: find.byType(TextButton)),
      );
      final Color? background = send.style?.backgroundColor?.resolve(<WidgetState>{});
      expect(background, const Color(0xFFF6C21C));
      expect(background, isNot(const Color(0xFFB42318)));
      expect(tester.getSize(button(fr.reportSend)).height, greaterThanOrEqualTo(72));
      expect(tester.getSize(button(fr.reportBack)).height, greaterThanOrEqualTo(64));
    });

    testWidgets('le champ et les boutons font au moins 48 dp', (tester) async {
      await pumpReport(tester, gateway);

      expect(tester.getSize(field()).height, greaterThanOrEqualTo(48));
      expect(tester.getSize(button(fr.reportSend)).height, greaterThanOrEqualTo(48));
      expect(tester.getSize(button(fr.reportBack)).height, greaterThanOrEqualTo(48));
    });
  });

  group('« Envoyer le signalement »', () {
    testWidgets('envoie le texte, ferme l\'écran ; la course est notée comme signalée', (tester) async {
      final ProviderContainer container = await pumpReport(tester, gateway);
      await type(tester, demoReportText);

      await tapSend(tester);
      await tester.pump();

      expect(gateway.calls, hasLength(1));
      expect(gateway.calls.single.rideId, demoRideId);
      expect(gateway.calls.single.description, demoReportText);
      expect(find.byType(ReportScreen), findsNothing);
      expect(find.text('lanceur-de-test'), findsOneWidget);
      expect(container.read(reportedRidesProvider), contains(demoRideId));
      expect(container.read(reportControllerProvider).text, '');
      expect(container.read(reportControllerProvider).rideId, isNull);
    });

    testWidgets('envoi en cours : bouton occupé et inactif, champ et retour inactifs', (tester) async {
      gateway.gate = Completer<void>();
      await pumpReport(tester, gateway);
      await type(tester, demoReportText);

      await tester.tap(button(fr.reportSend));
      await tester.pump(const Duration(milliseconds: 100));

      expect(button(fr.reportSendBusy), findsOneWidget);
      expect(isActive(tester, fr.reportSendBusy), isFalse);
      expect(isActive(tester, fr.reportBack), isFalse);
      expect(tester.widget<TextField>(field()).enabled, isFalse);
      expect(find.text(fr.reportSendingText), findsOneWidget);
      // Le geste « retour » du système ne ferme pas l'écran pendant l'envoi.
      expect(find.byWidgetPredicate((Widget w) => w is PopScope && !w.canPop), findsWidgets);
      // Un second toucher ne renvoie rien.
      await tester.tap(button(fr.reportSendBusy));
      await tester.pump();
      expect(gateway.calls, hasLength(1));

      gateway.gate!.complete();
      await tester.pumpAndSettle();
      expect(find.byType(ReportScreen), findsNothing);
    });

    for (final ({ReportDecline decline, String title, String text}) c in <({ReportDecline decline, String title, String text})>[
      (
        decline: ReportDecline.notReportable,
        title: 'Signalement impossible',
        text: 'Dans son état actuel, cette course ne peut pas faire l’objet d’un signalement.',
      ),
      (
        decline: ReportDecline.forbidden,
        title: 'Signalement refusé',
        text: 'Vous n’avez pas accès à cette course.',
      ),
      (
        decline: ReportDecline.notFound,
        title: 'Course introuvable',
        text: 'FIDJU ne retrouve pas cette course.',
      ),
    ]) {
      testWidgets('refus ${c.decline.name} : gabarit « formulaire », « Rien n\'a été envoyé. »', (tester) async {
        gateway.results.add(ReportDeclined(c.decline, traceId: 'DEMO-TRACE-0042'));
        final ProviderContainer container = await pumpReport(tester, gateway);
        await type(tester, demoReportText);

        await tester.tap(button(fr.reportSend));
        await tester.pumpAndSettle();

        expect(find.text(c.title), findsOneWidget);
        expect(find.text(c.text), findsOneWidget);
        expect(find.text('Rien n’a été envoyé.'), findsOneWidget);
        expect(find.text(fr.serviceTrace('DEMO-TRACE-0042')), findsOneWidget);
        expect(find.text(fr.reportSend), findsNothing);
        expect(find.text(demoReportText), findsNothing, reason: 'le texte n\'est plus montré');
        expect(container.read(reportControllerProvider).text, '');

        await tester.tap(find.text(fr.reportBack));
        await tester.pumpAndSettle();
        await tester.pump();
        expect(find.byType(ReportScreen), findsNothing);
        expect(container.read(reportedRidesProvider), isEmpty, reason: 'rien n\'a été enregistré');
      });
    }

    testWidgets('délai dépassé puis 403 : refus sans « Rien n\'a été envoyé. », il dit « non confirmé »', (tester) async {
      gateway.results
        ..add(const ReportRetry(offline: false, failure: ReportFailure.serverBusy))
        ..add(const ReportDeclined(ReportDecline.forbidden));
      await pumpReport(tester, gateway);
      await type(tester, demoReportText);
      await tapSend(tester);
      await tapSend(tester);

      expect(find.text(fr.reportForbiddenTitle), findsOneWidget);
      expect(find.text(fr.reportDeclinedNext), findsNothing);
      expect(find.text(fr.reportDeclinedUnconfirmed), findsOneWidget);
    });

    testWidgets('délai dépassé puis 401 : texte et verrou gardés, le renvoi reste possible', (tester) async {
      gateway.results
        ..add(const ReportRetry(offline: false, failure: ReportFailure.serverBusy))
        ..add(const ReportRefused(ReportFailure.sessionRequired));
      await pumpReport(tester, gateway);
      await type(tester, demoReportText);
      await tapSend(tester);
      await tapSend(tester);

      expect(find.text(fr.rideFailureSessionRequired), findsOneWidget);
      expect(tester.widget<TextField>(field()).enabled, isFalse);
      expect(isActive(tester, fr.reportSend), isTrue);

      await tapSend(tester);
      expect(gateway.calls, hasLength(3));
      expect(gateway.calls[2].key, gateway.calls[0].key);
    });

    testWidgets('délai dépassé puis refus sans code connu : le texte dit « non confirmé »', (tester) async {
      gateway.results
        ..add(const ReportRetry(offline: false, failure: ReportFailure.serverBusy))
        ..add(const ReportRefused(ReportFailure.refused));
      await pumpReport(tester, gateway);
      await type(tester, demoReportText);
      await tapSend(tester);
      await tapSend(tester);

      expect(find.text(fr.reportFailureRefusedUnconfirmed), findsOneWidget);
      expect(find.text(fr.reportFailureRefused), findsNothing);
    });

    testWidgets('le champ ne porte aucun indice de saisie automatique', (tester) async {
      await pumpReport(tester, gateway);

      expect(tester.widget<TextField>(field()).autofillHints, isNull);
    });

    testWidgets('401 : le texte reste, l\'écran dit pourquoi, la saisie est libre', (tester) async {
      gateway.results.add(const ReportRefused(ReportFailure.sessionRequired, traceId: 'T-401'));
      await pumpReport(tester, gateway);
      await type(tester, demoReportText);

      await tapSend(tester);

      expect(find.byType(ReportScreen), findsOneWidget);
      expect(find.text(fr.rideFailureSessionRequired), findsOneWidget);
      expect(find.text(fr.rideTrace('T-401')), findsOneWidget);
      expect(find.text(demoReportText), findsOneWidget);
      expect(isActive(tester, fr.reportSend), isTrue);
      expect(tester.widget<TextField>(field()).enabled, isTrue);
    });

    testWidgets('400 : refus définitif, texte de refus, la saisie reste libre', (tester) async {
      gateway.results.add(const ReportRefused(ReportFailure.refused));
      await pumpReport(tester, gateway);
      await type(tester, demoReportText);

      await tapSend(tester);

      expect(find.text(fr.reportFailureRefused), findsOneWidget);
      expect(tester.widget<TextField>(field()).enabled, isTrue);
    });

    testWidgets('réponse non reçue : « pas confirmé », texte verrouillé ; même clé au second toucher', (tester) async {
      gateway.results.add(const ReportRetry(offline: false, failure: ReportFailure.serverBusy));
      await pumpReport(tester, gateway);
      await type(tester, demoReportText);

      await tapSend(tester);
      expect(find.text(fr.reportFailureBusy), findsOneWidget);
      expect(find.text(fr.reportReady), findsNothing);
      expect(tester.widget<TextField>(field()).enabled, isFalse);
      expect(isActive(tester, fr.reportSend), isTrue);

      await tapSend(tester);

      expect(gateway.calls, hasLength(2));
      expect(gateway.calls[1].key, gateway.calls[0].key);
      expect(gateway.calls[1].description, gateway.calls[0].description);
      expect(find.byType(ReportScreen), findsNothing);
    });

    testWidgets('demande en cours de traitement : texte de renvoi dédié', (tester) async {
      gateway.results.add(const ReportRetry(offline: false, failure: ReportFailure.inProgress));
      await pumpReport(tester, gateway);
      await type(tester, demoReportText);

      await tapSend(tester);

      expect(find.text(fr.reportFailureInProgress), findsOneWidget);
    });

    testWidgets('erreur interne : texte dédié, rien d\'affirmé, même clé au renvoi', (tester) async {
      gateway.error = StateError('panne');
      await pumpReport(tester, gateway);
      await type(tester, demoReportText);

      await tapSend(tester);
      expect(find.text(fr.reportFailureUnexpected), findsOneWidget);
      gateway.error = null;
      await tapSend(tester);

      expect(gateway.calls[1].key, gateway.calls[0].key);
      expect(find.byType(ReportScreen), findsNothing);
    });

    testWidgets('coupure pendant l\'envoi : « pas confirmé », jamais « rien n\'a été envoyé »', (tester) async {
      gateway.results.add(const ReportRetry(offline: true));
      await pumpReport(tester, gateway);
      await type(tester, demoReportText);

      await tapSend(tester);

      expect(find.text(fr.reportOfflineUncertain), findsOneWidget);
      expect(find.text(fr.reportOfflineReason), findsNothing);
      expect(find.text(fr.reportDeclinedNext), findsNothing);
    });

    testWidgets('coupure puis retour du réseau : « pas confirmé », texte verrouillé, même clé au renvoi', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus();
      gateway.results.add(const ReportRetry(offline: true));
      await pumpReport(tester, gateway, network: network);
      await type(tester, demoReportText);
      await tapSend(tester);
      expect(find.text(fr.reportOfflineUncertain), findsOneWidget);

      network.online = true;
      network.changes.add(true);
      await tester.runAsync(() => Future<void>.delayed(Duration.zero));
      await tester.pumpAndSettle();

      expect(find.text(fr.reportOfflineUncertain), findsNothing);
      expect(find.text(fr.reportFailureBusy), findsOneWidget);
      expect(find.text(fr.reportReady), findsNothing);
      expect(find.byIcon(Icons.error_outline), findsOneWidget);
      expect(tester.widget<TextField>(field()).enabled, isFalse);

      await tapSend(tester);
      expect(gateway.calls, hasLength(2));
      expect(gateway.calls[1].key, gateway.calls[0].key);
      expect(find.byType(ReportScreen), findsNothing);
    });
  });

  group('sans réseau', () {
    testWidgets('bouton inactif, texte du design, aucun envoi, rien d\'annoncé comme envoyé', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpReport(tester, gateway, network: network);

      await type(tester, demoReportText);

      expect(find.text(fr.reportOfflineBanner), findsOneWidget);
      expect(find.text(fr.reportOfflineReason), findsOneWidget);
      expect(find.text(fr.reportReady), findsNothing);
      expect(isActive(tester, fr.reportSend), isFalse);
      await tester.tap(button(fr.reportSend));
      await tester.pumpAndSettle();
      expect(gateway.calls, isEmpty);
      // Jamais « Actions en attente d'envoi » ni « sera envoyé au retour du réseau ».
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      expect(find.text(fr.queueSee), findsNothing);
      // « Revenir à la course » reste possible.
      expect(isActive(tester, fr.reportBack), isTrue);
    });

    testWidgets('retour du réseau : le bouton redevient actif', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpReport(tester, gateway, network: network);
      await type(tester, demoReportText);
      expect(isActive(tester, fr.reportSend), isFalse);

      network.online = true;
      network.changes.add(true);
      await tester.runAsync(() => Future<void>.delayed(Duration.zero));
      await tester.pump();

      expect(find.text(fr.reportOfflineReason), findsNothing);
      expect(find.text(fr.reportOfflineBanner), findsNothing);
      expect(isActive(tester, fr.reportSend), isTrue);
    });

    testWidgets('sans réseau, texte à 100 % : le champ est entier, sans défilement, sous le bandeau', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpReport(tester, gateway, network: network);

      expect(find.text(fr.reportOfflineBanner), findsOneWidget);
      final Rect rect = tester.getRect(field());
      expect(rect.height, greaterThanOrEqualTo(96));
      expect(rect.top, greaterThanOrEqualTo(tester.getRect(find.text(fr.reportOfflineBanner)).bottom));
      expect(rect.bottom, lessThanOrEqualTo(800));
      expect(bodyScroller(tester).position.maxScrollExtent, 0, reason: 'tout tient sans défiler');
      expect(find.text(fr.reportOfflineReason), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  });

  group('texte agrandi et clavier ouvert : le champ garde ses trois lignes, tout l\'écran défile', () {
    /// Le champ est au moins de 96 dp, entier dans la fenêtre visible (au-dessus du clavier) une
    /// fois amené par le défilement ; « Envoyer » est atteignable et touchable de la même façon.
    Future<void> expectUsable(WidgetTester tester, {required double visibleBottom}) async {
      await tester.ensureVisible(field());
      await tester.pumpAndSettle();
      final Rect input = tester.getRect(field());
      expect(input.height, greaterThanOrEqualTo(96));
      expect(input.top, greaterThanOrEqualTo(0));
      expect(input.bottom, lessThanOrEqualTo(visibleBottom));

      await tester.ensureVisible(button(fr.reportSend));
      await tester.pumpAndSettle();
      final Rect send = tester.getRect(button(fr.reportSend));
      expect(send.height, greaterThanOrEqualTo(72));
      expect(send.top, greaterThanOrEqualTo(0));
      expect(send.bottom, lessThanOrEqualTo(visibleBottom));
      await tester.tap(button(fr.reportSend));
      await tester.pumpAndSettle();
      expect(gateway.calls, hasLength(1));
      expect(tester.takeException(), isNull);
    }

    for (final double scale in <double>[1.15, 1.3, 2.0]) {
      testWidgets('texte à ${(scale * 100).round()} % : champ de 96 dp et plus dans la fenêtre, « Envoyer » atteignable', (tester) async {
        await pumpReport(tester, gateway, textScale: scale);
        await type(tester, demoReportText);

        // La pastille et la carte « Prise en charge » sont repliées.
        expect(find.text(fr.rideStatusPaid), findsNothing);
        expect(find.text(fr.ridePickupTitle), findsNothing);
        await expectUsable(tester, visibleBottom: 800);
      });

      testWidgets('texte à ${(scale * 100).round()} %, clavier ouvert : champ de 96 dp et plus au-dessus du clavier', (tester) async {
        await pumpReport(tester, gateway, textScale: scale, keyboard: 300);
        await type(tester, demoReportText);

        // Sans défiler : au moins deux lignes du champ (64 dp) au-dessus du clavier.
        expect(tester.getRect(field()).top + 64, lessThanOrEqualTo(500));
        await expectUsable(tester, visibleBottom: 500);
      });
    }

    testWidgets('le clavier s\'ouvre sur le champ touché : le champ garde son focus et son texte', (tester) async {
      await pumpReport(tester, gateway);
      addTearDown(tester.view.resetViewInsets);
      await tester.tap(field());
      await tester.pump();
      await type(tester, 'Le passager a');
      final EditableTextState before = tester.state<EditableTextState>(find.byType(EditableText));
      expect(before.widget.focusNode.hasFocus, isTrue);

      // Le clavier du système monte : le gabarit change sous le champ déjà touché.
      tester.view.viewInsets = FakeViewPadding(bottom: 300 * tester.view.devicePixelRatio);
      await tester.pumpAndSettle();

      final EditableTextState after = tester.state<EditableTextState>(find.byType(EditableText));
      expect(after, same(before), reason: 'le champ ne doit pas être recréé');
      expect(after.widget.focusNode.hasFocus, isTrue);
      expect(find.text('Le passager a'), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('texte à 100 %, clavier ouvert : pastille et carte repliées, champ au-dessus du clavier', (tester) async {
      await pumpReport(tester, gateway, keyboard: 300);
      await type(tester, demoReportText);

      expect(find.text(fr.ridePickupTitle), findsNothing);
      await expectUsable(tester, visibleBottom: 500);
    });

    testWidgets('texte à 130 %, sans réseau : champ de 96 dp et plus, raison au-dessus des boutons', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpReport(tester, gateway, network: network, textScale: 1.3);

      await tester.ensureVisible(field());
      await tester.pumpAndSettle();
      expect(tester.getRect(field()).height, greaterThanOrEqualTo(96));
      expect(tester.getRect(field()).bottom, lessThanOrEqualTo(800));
      await tester.ensureVisible(button(fr.reportSend));
      await tester.pumpAndSettle();
      expect(
        tester.getRect(find.text(fr.reportOfflineReason)).bottom,
        lessThanOrEqualTo(tester.getRect(button(fr.reportSend)).top),
      );
      expect(tester.takeException(), isNull);
    });

    testWidgets('texte à 200 % : l\'indice de défilement s\'affiche puis disparaît en fin d\'écran', (tester) async {
      await pumpReport(tester, gateway, textScale: 2.0);
      await type(tester, demoReportText);

      final ScrollableState scroller = bodyScroller(tester);
      expect(scroller.position.maxScrollExtent, greaterThan(0));
      expect(find.byKey(const ValueKey<String>('scroll-hint')), findsOneWidget);

      scroller.position.jumpTo(scroller.position.maxScrollExtent);
      await tester.pump();
      await tester.pump();
      expect(find.byKey(const ValueKey<String>('scroll-hint')), findsNothing);
    });

    testWidgets('texte à 200 % : un message d\'échec défile avec l\'écran, au-dessus des boutons', (tester) async {
      gateway.results.add(const ReportRetry(offline: false, failure: ReportFailure.serverBusy));
      await pumpReport(tester, gateway, textScale: 2.0);
      await type(tester, demoReportText);

      await tester.ensureVisible(button(fr.reportSend));
      await tester.pumpAndSettle();
      await tester.tap(button(fr.reportSend));
      await tester.pumpAndSettle();

      await tester.ensureVisible(find.text(fr.reportFailureBusy));
      await tester.pumpAndSettle();
      final Rect failure = tester.getRect(find.text(fr.reportFailureBusy));
      expect(failure.top, greaterThanOrEqualTo(0));
      expect(failure.bottom, lessThanOrEqualTo(800));
      expect(failure.bottom, lessThanOrEqualTo(tester.getRect(button(fr.reportSend)).top));
      expect(tester.takeException(), isNull);
    });
  });

  group('« Revenir à la course »', () {
    testWidgets('ferme l\'écran sans rien envoyer, et vide le texte', (tester) async {
      final ProviderContainer container = await pumpReport(tester, gateway);
      await type(tester, demoReportText);

      await tester.tap(button(fr.reportBack));
      await tester.pumpAndSettle();
      await tester.pump();

      expect(find.byType(ReportScreen), findsNothing);
      expect(gateway.calls, isEmpty);
      expect(container.read(reportedRidesProvider), isEmpty);
      expect(container.read(reportControllerProvider).text, '');
      expect(container.read(reportControllerProvider).rideId, isNull);
    });

    testWidgets('rouvrir l\'écran ne remontre jamais le texte précédent', (tester) async {
      await pumpReport(tester, gateway);
      await type(tester, demoReportText);
      await tester.tap(button(fr.reportBack));
      await tester.pumpAndSettle();
      await tester.pump();

      await tester.tap(find.text('lanceur-de-test'));
      await tester.pumpAndSettle();

      expect(tester.widget<TextField>(field()).controller!.text, '');
      expect(isActive(tester, fr.reportSend), isFalse);
    });
  });

  group('fin de session', () {
    testWidgets('l\'écran se ferme et le texte est vidé ; la réponse tardive est ignorée', (tester) async {
      gateway.gate = Completer<void>();
      final ProviderContainer container = await pumpReport(tester, gateway);
      await type(tester, demoReportText);
      await tester.tap(button(fr.reportSend));
      await tester.pump(const Duration(milliseconds: 100));

      // Fin de session, comme `ServiceScopeListener` : invalidé puis relu tout de suite.
      container
        ..invalidate(reportControllerProvider)
        ..invalidate(reportedRidesProvider);
      container.read(reportControllerProvider);
      await tester.pumpAndSettle();
      gateway.gate!.complete();
      await tester.pumpAndSettle();

      expect(find.byType(ReportScreen), findsNothing);
      expect(container.read(reportControllerProvider).text, '');
      expect(container.read(reportedRidesProvider), isEmpty);
    });
  });
}
