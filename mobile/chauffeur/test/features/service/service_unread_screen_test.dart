import 'dart:async';

import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/offline_strip.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import 'service_fakes.dart';

/// Accueil du chauffeur quand le service n'a pas pu être lu après une coupure au
/// démarrage (L1-MOB-00f, issue #699, proposition 63, option B du 17 décembre 2026).
void main() {
  setUpAll(DakarTime.ensureInitialized);

  final AppLocalizations fr = frTexts();
  const NetworkUnavailable offline = NetworkUnavailable(NetworkFailure.unreachable);

  Finder button(String label) => find.widgetWithText(ServiceButton, label);

  FakeShiftGateway unreadGateway() => FakeShiftGateway()..loadError = offline;

  group('service non lu : titre neutre, deux boutons', () {
    testWidgets('carte « Votre service » et phrase de lecture impossible ; rien d\'affirmé sur le service', (
      tester,
    ) async {
      await pumpService(tester, unreadGateway());

      expect(fr.serviceUnreadTitle, 'Votre service');
      expect(find.text(fr.serviceUnreadTitle), findsOneWidget);
      expect(find.text(fr.serviceLoadFailedText), findsOneWidget);
      expect(find.byIcon(Icons.info_outline), findsWidgets);
      // Ni « Hors service », ni rappel de position, ni consigne d'ouverture.
      expect(find.text(fr.serviceOffDutyTitle), findsNothing);
      expect(find.textContaining('Hors service'), findsNothing);
      expect(find.text(fr.serviceOffDutyPosition), findsNothing);
      expect(find.text(fr.serviceOffDutyHint), findsNothing);
      expect(find.byIcon(Icons.power_settings_new), findsNothing);
      // Bandeau « Hors réseau » conservé, en-tête sans véhicule.
      expect(find.byType(OfflineStrip), findsOneWidget);
      expect(find.text('Véhicule inconnu'), findsNothing);
      expect(find.text('Tricycle 02'), findsNothing);
      expect(find.text('DEMO-ZG-02'), findsNothing);
    });

    testWidgets('« Prendre mon service » principal (72 dp), « Actualiser » secondaire (64 dp)', (
      tester,
    ) async {
      await pumpService(tester, unreadGateway());

      final Size start = tester.getSize(button(fr.serviceStart));
      final Size refresh = tester.getSize(button(fr.serviceRefresh));
      expect(start.height, greaterThanOrEqualTo(72));
      expect(refresh.height, inInclusiveRange(64, 71));
      expect(start.width, greaterThanOrEqualTo(48));
      expect(refresh.width, greaterThanOrEqualTo(48));
      expect(
        tester.getTopLeft(button(fr.serviceStart)).dy,
        lessThan(tester.getTopLeft(button(fr.serviceRefresh)).dy),
      );
      expect(tester.widget<ServiceButton>(button(fr.serviceStart)).kind, ServiceButtonKind.primary);
      expect(tester.widget<ServiceButton>(button(fr.serviceRefresh)).kind, ServiceButtonKind.secondary);
      expect(tester.widget<ServiceButton>(button(fr.serviceRefresh)).onPressed, isNotNull);
    });

    testWidgets('« Prendre mon service » reste offert sans réseau : le contrôle s\'ouvre', (tester) async {
      await pumpService(tester, unreadGateway());

      await tester.tap(button(fr.serviceStart));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceCheckTiresAndBrakes), findsOneWidget);
    });

    testWidgets('« Actualiser » relit le service : l\'accueil complet revient, « Actualiser » disparaît', (
      tester,
    ) async {
      final FakeShiftGateway gateway = unreadGateway();
      await pumpService(tester, gateway);
      expect(gateway.loadCount, 1);

      gateway.loadError = null;
      await tester.tap(button(fr.serviceRefresh));
      await tester.pumpAndSettle();

      expect(gateway.loadCount, 2);
      expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
      expect(find.text(fr.serviceOffDutyPosition), findsOneWidget);
      expect(find.text('Tricycle 02'), findsOneWidget);
      expect(find.text(fr.serviceUnreadTitle), findsNothing);
      expect(button(fr.serviceRefresh), findsNothing);
      expect(find.byType(OfflineStrip), findsNothing);
    });

    testWidgets('lecture en cours : message de lecture, aucun bouton', (tester) async {
      final FakeShiftGateway gateway = unreadGateway();
      await pumpService(tester, gateway);

      final Completer<void> release = Completer<void>();
      addTearDown(() => release.isCompleted ? null : release.complete());
      gateway
        ..loadError = null
        ..loadGate = release;
      await tester.tap(button(fr.serviceRefresh));
      await tester.pump();

      expect(find.text(fr.serviceLoading), findsOneWidget);
      expect(button(fr.serviceRefresh), findsNothing);
      expect(button(fr.serviceStart), findsNothing);
      expect(find.text(fr.serviceUnreadTitle), findsNothing);

      release.complete();
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
    });

    testWidgets('au retour du réseau, le téléphone relit seul : l\'accueil complet revient', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus();
      final FakeShiftGateway gateway = unreadGateway();
      await pumpService(tester, gateway, network: network);
      expect(find.text(fr.serviceUnreadTitle), findsOneWidget);

      gateway.loadError = null;
      network.changes.add(true);
      await tester.pumpAndSettle();

      expect(gateway.loadCount, 2);
      expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
      expect(find.text('Tricycle 02'), findsOneWidget);
      expect(button(fr.serviceRefresh), findsNothing);
    });

    testWidgets('au retour du réseau, service déjà ouvert : « Disponible »', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus();
      final FakeShiftGateway gateway = unreadGateway();
      final ProviderContainer container = await pumpService(tester, gateway, network: network);

      gateway
        ..loadError = null
        ..context = ServiceContext(openShift: demoShift());
      network.changes.add(true);
      await tester.pumpAndSettle();

      expect(container.read(serviceControllerProvider).phase, ServicePhase.available);
      expect(find.text(fr.serviceUnreadTitle), findsNothing);
      expect(find.text(fr.serviceOffDutyTitle), findsNothing);
    });
  });

  group('réseau revenu pendant le contrôle du véhicule', () {
    testWidgets('le contrôle reste tel quel ; au retour à l\'accueil, le service est relu et l\'accueil complet revient', (
      tester,
    ) async {
      final FakeNetworkStatus network = FakeNetworkStatus();
      final FakeShiftGateway gateway = unreadGateway();
      final ProviderContainer container = await pumpService(tester, gateway, network: network);

      await tester.tap(button(fr.serviceStart));
      await tester.pumpAndSettle();
      await tapPoint(tester, fr.serviceCheckTiresAndBrakes);

      gateway.loadError = null;
      network.changes.add(true);
      await tester.pumpAndSettle();

      expect(gateway.loadCount, 1, reason: 'la relecture ne remplace pas le contrôle');
      expect(find.text(fr.serviceChecklistTitle), findsOneWidget);
      expect(container.read(serviceControllerProvider).checked, <ChecklistPoint>{ChecklistPoint.tiresAndBrakes});

      container.read(serviceControllerProvider.notifier).cancelOpening();
      await tester.pumpAndSettle();

      expect(gateway.loadCount, 2);
      expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
      expect(find.text(fr.serviceOffDutyPosition), findsOneWidget);
      expect(find.text('Tricycle 02'), findsOneWidget);
      expect(find.text(fr.serviceUnreadTitle), findsNothing);
      expect(button(fr.serviceRefresh), findsNothing);
      expect(find.byType(OfflineStrip), findsNothing);
    });
  });

  group('service lu : accueil inchangé', () {
    testWidgets('« Hors service » complet, véhicule en en-tête, un seul bouton', (tester) async {
      await pumpService(tester, FakeShiftGateway());

      expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
      expect(find.text(fr.serviceOffDutyPosition), findsOneWidget);
      expect(find.text(fr.serviceOffDutyHint), findsOneWidget);
      expect(find.text(fr.serviceUnreadTitle), findsNothing);
      expect(find.text(fr.serviceLoadFailedText), findsNothing);
      expect(find.text('Tricycle 02'), findsOneWidget);
      expect(button(fr.serviceStart), findsOneWidget);
      expect(button(fr.serviceRefresh), findsNothing);
      expect(find.byType(OfflineStrip), findsNothing);
    });
  });

  group('texte agrandi : aucun débordement, « Actualiser » atteignable', () {
    // À 130 %, la police de test (plus large qu'Outfit) fait défiler le corps : l'absence
    // d'indice est vérifiée avec les vraies polices, dans `service_unread_captures_test.dart`.
    testWidgets('100 % : le vide sous le texte ne fait pas apparaître l\'indice de défilement', (tester) async {
      await pumpService(tester, unreadGateway());
      await tester.pumpAndSettle();

      expect(find.byKey(const ValueKey<String>('scroll-hint')), findsNothing);
    });

    testWidgets('130 % : aucun débordement, « Actualiser » visible sans défiler', (tester) async {
      await pumpService(tester, unreadGateway(), textScale: 1.3);

      expect(tester.takeException(), isNull);
      expect(find.text(fr.serviceUnreadTitle), findsOneWidget);
      expect(button(fr.serviceStart), findsOneWidget);
      expect(button(fr.serviceRefresh), findsOneWidget);
      final Rect refresh = tester.getRect(button(fr.serviceRefresh));
      expect(refresh.bottom, lessThanOrEqualTo(800));
      expect(refresh.top, greaterThanOrEqualTo(0));
      expect(refresh.height, greaterThanOrEqualTo(64));
      expect(tester.getRect(button(fr.serviceStart)).height, greaterThanOrEqualTo(72));
    });

    // La police des tests est plus large que Outfit : à 200 %, le bouton peut y demander un
    // défilement. Avec les vraies polices, la capture 03
    // (`service_unread_captures_test.dart`) montre le bouton visible sans défiler.
    testWidgets('200 % : aucun débordement, « Actualiser » atteignable et il relance la lecture', (tester) async {
      final FakeShiftGateway gateway = unreadGateway();
      await pumpService(tester, gateway, textScale: 2.0);

      expect(tester.takeException(), isNull);
      expect(find.text(fr.serviceUnreadTitle), findsOneWidget);
      expect(button(fr.serviceStart), findsOneWidget);
      expect(button(fr.serviceRefresh), findsOneWidget);
      // Le corps défile à 200 % : l'indice est là, et le vide laisse la dernière ligne le dépasser.
      expect(find.byKey(const ValueKey<String>('scroll-hint')), findsOneWidget);

      await tester.ensureVisible(button(fr.serviceRefresh));
      await tester.pumpAndSettle();
      final Rect refresh = tester.getRect(button(fr.serviceRefresh));
      expect(refresh.top, greaterThanOrEqualTo(0));
      expect(refresh.bottom, lessThanOrEqualTo(800));
      expect(refresh.height, greaterThanOrEqualTo(64));
      expect(tester.getRect(button(fr.serviceStart)).height, greaterThanOrEqualTo(72));

      expect(gateway.loadCount, 1);
      await tester.tap(button(fr.serviceRefresh));
      await tester.pumpAndSettle();
      expect(gateway.loadCount, 2);
      expect(tester.takeException(), isNull);
    });
  });
}
