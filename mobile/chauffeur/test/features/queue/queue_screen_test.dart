import 'dart:async';

import 'package:chauffeur/features/offer/offer_format.dart' show formatXof;
import 'package:chauffeur/features/queue/queue_screen.dart';
import 'package:chauffeur/features/ride/widgets/offline_strip.dart';
import 'package:chauffeur/features/service/widgets/offline_strip.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'queue_fakes.dart';

/// Écran « En attente d'envoi » (maquette `c_file`, proposition 34), téléphone en
/// portrait 360 × 800 dp.
void main() {
  final AppLocalizations fr = frTexts();

  setUpAll(DakarTime.ensureInitialized);

  Finder service(String label) => find.widgetWithText(ServiceButton, label);

  VoidCallback? onPressed(WidgetTester tester, Finder finder) => tester
      .widget<TextButton>(find.descendant(of: finder, matching: find.byType(TextButton)))
      .onPressed;

  /// Le texte est entièrement dans l'écran de 360 × 800.
  void expectOnScreen(WidgetTester tester, Finder finder) {
    final Rect rect = tester.getRect(finder);
    expect(rect.left, greaterThanOrEqualTo(0));
    expect(rect.right, lessThanOrEqualTo(360));
    expect(rect.top, greaterThanOrEqualTo(0));
    expect(rect.bottom, lessThanOrEqualTo(800));
  }

  group('actions en attente (critère 1)', () {
    testWidgets('titre, nombre d’actions gardées et une ligne par action avec son état', (tester) async {
      await pumpQueue(tester, FakeQueueGateway(<OutboxPendingAction>[completeAction(), cashAction()]));

      expect(find.byType(QueueScreen), findsOneWidget);
      expect(find.text(fr.queueTitle), findsOneWidget);
      expect(find.text(fr.queueSubWaiting(2)), findsOneWidget);
      // Une ligne par action : type, repère (montant) et heure de mise en file.
      expect(find.byType(QueueLineTile), findsNWidgets(2));
      expect(find.text(fr.queueActionCompleteRide), findsOneWidget);
      expect(find.text(fr.queueActionCash), findsOneWidget);
      expect(find.text('10:09'), findsOneWidget);
      expect(find.text(fr.queueLineWithRef(fr.queueAmount('500'), '10:12')), findsOneWidget);
      expect(find.text(fr.queueTagWaiting), findsNWidgets(2));
      expect(find.text(fr.queueTagSent), findsNothing);
      expect(find.text(fr.queueHint), findsOneWidget);
      expect(find.text(fr.queueTitleDone), findsNothing);
    });

    testWidgets('une alerte de sécurité gardée a son libellé, sans montant ni course affichée', (tester) async {
      await pumpQueue(tester, FakeQueueGateway(<OutboxPendingAction>[alertAction()]));

      expect(find.text(fr.queueActionAlert), findsOneWidget);
      expect(find.text(fr.queueActionOther), findsNothing);
      expect(find.text(fr.queueTagWaiting), findsOneWidget);
      expect(find.text('10:09'), findsOneWidget);
    });

    testWidgets('une action autre que l\'alerte n\'est pas prise pour une alerte', (tester) async {
      await pumpQueue(tester, FakeQueueGateway(<OutboxPendingAction>[completeAction()]));

      expect(find.text(fr.queueActionAlert), findsNothing);
    });

    testWidgets('une seule action : le sous-titre est au singulier', (tester) async {
      await pumpQueue(tester, FakeQueueGateway(<OutboxPendingAction>[completeAction()]));
      expect(find.text(fr.queueSubWaiting(1)), findsOneWidget);
      expect(fr.queueSubWaiting(1), contains('1 action est gardée'));
    });

    testWidgets('un grand montant est écrit avec ses milliers', (tester) async {
      await pumpQueue(
        tester,
        FakeQueueGateway(<OutboxPendingAction>[cashAction(amountXof: 12500)]),
      );
      expect(
        find.text(fr.queueLineWithRef(fr.queueAmount(formatXof(12500)), '10:12')),
        findsOneWidget,
      );
    });

    testWidgets('l’heure est l’heure de Dakar de la mise en file', (tester) async {
      await pumpQueue(
        tester,
        FakeQueueGateway(<OutboxPendingAction>[completeAction(at: DateTime.utc(2026, 12, 6, 23, 59))]),
      );
      expect(find.text('23:59'), findsOneWidget);
    });

    testWidgets('aucune action ne se supprime depuis l’écran', (tester) async {
      final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[
        completeAction(),
        cashAction(),
      ]);
      await pumpQueue(tester, gateway);

      expect(find.byType(Dismissible), findsNothing);
      expect(find.byType(IconButton), findsNothing);
      expect(find.byIcon(Icons.delete_outline), findsNothing);
      expect(find.byIcon(Icons.close), findsNothing);
      expect(find.textContaining('Supprimer'), findsNothing);
      expect(find.textContaining('Annuler'), findsNothing);
      // Seuls deux boutons : relancer l'envoi, revenir.
      expect(find.byType(ServiceButton), findsNWidgets(2));
      await tester.drag(find.byType(QueueLineTile).first, const Offset(-300, 0));
      await tester.pumpAndSettle();
      expect(find.byType(QueueLineTile), findsNWidgets(2));
      expect(gateway.items, hasLength(2));
    });

    testWidgets('file vide à l’ouverture : le dit, sans prétendre que tout est envoyé', (tester) async {
      await pumpQueue(tester, FakeQueueGateway());
      expect(find.text(fr.queueTitleEmpty), findsOneWidget);
      expect(find.text(fr.queueTitleDone), findsNothing);
      expect(service(fr.queueRetry), findsNothing);
      expect(service(fr.queueBackToService), findsOneWidget);
    });
  });

  group('réessayer sans réseau (critère 2)', () {
    testWidgets('« Toujours pas de réseau. » et aucune action perdue', (tester) async {
      final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[
        completeAction(),
        cashAction(),
      ]);
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpQueue(tester, gateway, network: network);

      expect(find.text(fr.queueStillOffline), findsNothing);
      await tester.tap(service(fr.queueRetry));
      await tester.pumpAndSettle();

      expect(gateway.retries, 1);
      expect(find.text(fr.queueStillOffline), findsOneWidget);
      expect(find.byType(QueueLineTile), findsNWidgets(2));
      expect(find.text(fr.queueTagWaiting), findsNWidgets(2));
      expect(find.text(fr.queueTitle), findsOneWidget);
      expect(gateway.items, hasLength(2));
      // Le bouton reste utilisable : on peut réessayer.
      expect(onPressed(tester, service(fr.queueRetry)), isNotNull);
    });

    testWidgets('pendant le renvoi : bouton inactif avec « Envoi en cours… »', (tester) async {
      final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[completeAction()]);
      final Completer<void> gate = Completer<void>();
      gateway.onRetry = () async {
        await gate.future;
        return <OutboxOutcome>[];
      };
      await pumpQueue(tester, gateway);

      await tester.tap(service(fr.queueRetry));
      await tester.pump();
      expect(service(fr.queueRetrying), findsOneWidget);
      expect(onPressed(tester, service(fr.queueRetrying)), isNull);

      gate.complete();
      await tester.pumpAndSettle();
      expect(service(fr.queueRetry), findsOneWidget);
    });

    testWidgets('réseau présent mais actions non parties : message sans « pas de réseau »', (tester) async {
      await pumpQueue(tester, FakeQueueGateway(<OutboxPendingAction>[completeAction()]));
      await tester.tap(service(fr.queueRetry));
      await tester.pumpAndSettle();
      expect(find.text(fr.queueStillWaiting), findsOneWidget);
      expect(find.text(fr.queueStillOffline), findsNothing);
    });
  });

  group('tout est envoyé (critère 3)', () {
    testWidgets('une action purgée sans résultat : ni « Tout est envoyé » ni « Les actions ont été envoyées »', (tester) async {
      final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[
        completeAction(),
        cashAction(),
      ]);
      await pumpQueue(tester, gateway);
      gateway.onRetry = () async {
        // Purgée par la file sans résultat (âge maximal) ; l'autre part.
        gateway.items.removeWhere((OutboxPendingAction a) => a.idempotencyKey == 'k-complete');
        gateway.publish();
        return <OutboxOutcome>[gateway.deliver('k-cash')];
      };
      await tester.tap(service(fr.queueRetry));
      await tester.pumpAndSettle();

      expect(find.text(fr.queueTitleDone), findsNothing);
      expect(find.text(fr.queueSubDone), findsNothing);
      expect(find.text(fr.queueTitleEnded), findsOneWidget);
      expect(find.text(fr.queueTagSent), findsOneWidget);
    });

    testWidgets('au retour du réseau, la file se vide : « Tout est envoyé », lignes « Envoyée »', (tester) async {
      final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[
        completeAction(),
        cashAction(),
      ]);
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpQueue(tester, gateway, network: network);
      await tester.tap(service(fr.queueRetry));
      await tester.pumpAndSettle();
      expect(find.text(fr.queueStillOffline), findsOneWidget);

      network.online = true;
      gateway.onRetry = () async => gateway.deliverAll();
      await tester.tap(service(fr.queueRetry));
      await tester.pumpAndSettle();

      expect(find.text(fr.queueTitleDone), findsOneWidget);
      expect(find.text(fr.queueSubDone), findsOneWidget);
      expect(find.text(fr.queueTagSent), findsNWidgets(2));
      expect(find.text(fr.queueTagWaiting), findsNothing);
      expect(find.text(fr.queueStillOffline), findsNothing);
      // Les lignes restent visibles, avec leur type et leur heure.
      expect(find.byType(QueueLineTile), findsNWidgets(2));
      expect(find.text(fr.queueActionCompleteRide), findsOneWidget);
      // Plus de relance ni de consigne : seulement le retour, geste principal.
      expect(service(fr.queueRetry), findsNothing);
      expect(find.text(fr.queueHint), findsNothing);
      final TextButton back = tester.widget<TextButton>(
        find.descendant(of: service(fr.queueBackToService), matching: find.byType(TextButton)),
      );
      expect(back.style!.backgroundColor!.resolve(<WidgetState>{}), FidjuColors.yellow);
    });

    testWidgets('le réseau revient sans toucher l’écran : les lignes passent à « Envoyée »', (tester) async {
      final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[
        completeAction(),
        cashAction(),
      ]);
      await pumpQueue(tester, gateway);

      // La file se vide d'elle-même (relance au retour du réseau).
      gateway.deliverAll();
      await tester.pumpAndSettle();

      expect(find.text(fr.queueTitleDone), findsOneWidget);
      expect(find.text(fr.queueTagSent), findsNWidgets(2));
    });

    testWidgets('« Revenir au service » ramène à l’écran d’origine', (tester) async {
      final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[completeAction()]);
      await pumpQueue(tester, gateway);
      gateway.deliverAll();
      await tester.pumpAndSettle();

      await tester.tap(service(fr.queueBackToService));
      await tester.pumpAndSettle();

      expect(find.byType(QueueScreen), findsNothing);
      expect(find.text(launcherText), findsOneWidget);
    });

    testWidgets('depuis une course : « Revenir à la course »', (tester) async {
      final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[completeAction()]);
      await pumpQueue(tester, gateway, fromRide: true);

      expect(service(fr.queueBackToRide), findsOneWidget);
      expect(service(fr.queueBackToService), findsNothing);

      gateway.deliverAll();
      await tester.pumpAndSettle();
      await tester.tap(service(fr.queueBackToRide));
      await tester.pumpAndSettle();

      expect(find.byType(QueueScreen), findsNothing);
      expect(find.text(launcherText), findsOneWidget);
    });

    testWidgets('on peut aussi revenir avant la fin de l’envoi : rien n’est perdu', (tester) async {
      final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[completeAction()]);
      await pumpQueue(tester, gateway);

      await tester.tap(service(fr.queueBackToService));
      await tester.pumpAndSettle();

      expect(find.byType(QueueScreen), findsNothing);
      expect(gateway.items, hasLength(1));
    });
  });

  group('action refusée au renvoi (critère 4)', () {
    testWidgets('« Refusée », jamais « Envoyée », et aucune suite affirmée', (tester) async {
      final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[
        completeAction(),
        cashAction(),
      ]);
      await pumpQueue(tester, gateway);

      gateway.deliver('k-cash', refused: true);
      await tester.pumpAndSettle();
      // Une action attend encore : l'écran reste « En attente d'envoi ».
      expect(find.text(fr.queueTitle), findsOneWidget);
      expect(find.text(fr.queueTagRefused), findsOneWidget);
      expect(find.text(fr.queueTagWaiting), findsOneWidget);
      expect(find.text(fr.queueSubRefused(1)), findsOneWidget);

      gateway.deliver('k-complete');
      await tester.pumpAndSettle();
      expect(find.text(fr.queueTitleEnded), findsOneWidget);
      expect(find.text(fr.queueTitleDone), findsNothing);
      expect(find.text(fr.queueSubDone), findsNothing);
      expect(find.text(fr.queueTagSent), findsOneWidget);
      expect(find.text(fr.queueTagRefused), findsOneWidget);
      expect(service(fr.queueRetry), findsNothing);
      expect(service(fr.queueBackToService), findsOneWidget);
      // Les textes ne disent rien du sort de l'action refusée.
      expect(find.textContaining('perdue'), findsNothing);
      expect(find.textContaining('supprim'), findsNothing);
      expect(find.textContaining('annul'), findsNothing);
    });
  });

  group('tailles et accessibilité (critère 5)', () {
    testWidgets('boutons de 72 et 64 dp, lignes de 56 dp au moins, tout visible sans défiler', (tester) async {
      await pumpQueue(tester, FakeQueueGateway(<OutboxPendingAction>[completeAction(), cashAction()]));

      final Rect retry = tester.getRect(service(fr.queueRetry));
      final Rect back = tester.getRect(service(fr.queueBackToService));
      expect(retry.height, greaterThanOrEqualTo(72));
      expect(back.height, greaterThanOrEqualTo(64));
      expect(retry.width, 328);
      expectOnScreen(tester, service(fr.queueRetry));
      expectOnScreen(tester, service(fr.queueBackToService));
      for (int i = 0; i < 2; i++) {
        expect(tester.getRect(find.byType(QueueLineTile).at(i)).height, greaterThanOrEqualTo(56));
      }
      expect(tester.takeException(), isNull);
    });

    testWidgets('texte à 130 % : aucun débordement, boutons toujours visibles', (tester) async {
      await pumpQueue(
        tester,
        FakeQueueGateway(<OutboxPendingAction>[completeAction(), cashAction()]),
        textScale: 1.3,
      );
      expect(tester.takeException(), isNull);
      expectOnScreen(tester, service(fr.queueRetry));
      expectOnScreen(tester, service(fr.queueBackToService));
    });

    testWidgets('étiquettes d’état : pictogramme doublé d’un libellé, contrastes AA', (tester) async {
      final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[
        completeAction(),
        cashAction(),
        completeAction(key: 'k-3'),
      ]);
      await pumpQueue(tester, gateway);
      gateway.deliver('k-cash');
      gateway.deliver('k-3', refused: true);
      await tester.pumpAndSettle();

      for (final (String label, IconData icon) in <(String, IconData)>[
        (fr.queueTagWaiting, Icons.schedule),
        (fr.queueTagSent, Icons.check_circle_outline),
        (fr.queueTagRefused, Icons.error_outline),
      ]) {
        final Finder tag = find.widgetWithText(QueueStatusTag, label);
        expect(tag, findsOneWidget, reason: label);
        expect(find.descendant(of: tag, matching: find.byIcon(icon)), findsOneWidget, reason: label);
      }
      double luminance(Color c) => c.computeLuminance();
      double contrast(Color a, Color b) {
        final double hi = luminance(a) > luminance(b) ? luminance(a) : luminance(b);
        final double lo = luminance(a) > luminance(b) ? luminance(b) : luminance(a);
        return (hi + 0.05) / (lo + 0.05);
      }

      expect(contrast(FidjuColors.black, FidjuColors.yellowLight), greaterThanOrEqualTo(4.5));
      expect(contrast(FidjuColors.green, FidjuColors.greenLight), greaterThanOrEqualTo(4.5));
      expect(contrast(FidjuColors.red, FidjuColors.redLight), greaterThanOrEqualTo(4.5));
    });

    testWidgets('le titre est annoncé comme en-tête', (tester) async {
      await pumpQueue(tester, FakeQueueGateway(<OutboxPendingAction>[completeAction()]));
      final Finder header = find.byWidgetPredicate(
        (Widget w) => w is Semantics && w.properties.header == true,
      );
      expect(find.descendant(of: header, matching: find.text(fr.queueTitle)), findsOneWidget);
    });
  });

  group('ligne à texte agrandi : l’étiquette passe sous le libellé', () {
    testWidgets('à 130 %, « Encaissement en espèces » n’est pas coupé et l’étiquette est dessous', (tester) async {
      final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      await pumpQueue(tester, gateway, textScale: 1.3);
      gateway.deliver('k-cash', refused: true);
      await tester.pumpAndSettle();

      final Rect label = tester.getRect(find.text(fr.queueActionCash));
      final Rect detail = tester.getRect(
        find.text(fr.queueLineWithRef(fr.queueAmount('500'), '10:12')),
      );
      final Rect tag = tester.getRect(find.byType(QueueStatusTag));
      expect(tag.top, greaterThanOrEqualTo(detail.bottom));
      expect(tag.left, label.left, reason: 'alignée à gauche, sous le libellé');
      expect(tester.takeException(), isNull);
    });

    testWidgets('à 100 %, l’étiquette reste à droite du libellé', (tester) async {
      await pumpQueue(tester, FakeQueueGateway(<OutboxPendingAction>[cashAction()]));
      final Rect label = tester.getRect(find.text(fr.queueActionCash));
      final Rect tag = tester.getRect(find.byType(QueueStatusTag));
      expect(tag.left, greaterThan(label.left));
      expect(tag.top, lessThan(label.bottom));
    });
  });

  group('bandeau : accessibilité', () {
    testWidgets('le bandeau touchable est un bouton au libellé complet', (tester) async {
      final SemanticsHandle handle = tester.ensureSemantics();
      usePhonePortrait(tester);
      await tester.pumpWidget(
        MaterialApp(
          theme: FidjuTheme.light(tablet: true),
          locale: const Locale('fr'),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          home: Scaffold(
            body: OfflineStrip(
              message: fr.serviceOfflineBanner,
              onSee: () {},
              seeLabel: fr.queueSee,
              seeSemanticLabel: fr.queueSeeSemantics,
            ),
          ),
        ),
      );
      expect(find.bySemanticsLabel(fr.queueSeeSemantics), findsOneWidget);
      final Finder button = find.byWidgetPredicate(
        (Widget w) => w is Semantics && w.properties.button == true && w.properties.label == fr.queueSeeSemantics,
      );
      expect(button, findsOneWidget);
      handle.dispose();
    });

    testWidgets('« Toujours pas de réseau. » est une zone annoncée', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpQueue(tester, FakeQueueGateway(<OutboxPendingAction>[completeAction()]), network: network);
      await tester.tap(service(fr.queueRetry));
      await tester.pumpAndSettle();
      final Finder live = find.byWidgetPredicate(
        (Widget w) => w is Semantics && w.properties.liveRegion == true,
      );
      expect(find.descendant(of: live, matching: find.text(fr.queueStillOffline)), findsOneWidget);
    });
  });

  group('bandeau « Hors réseau » touchable (« Voir »)', () {
    Future<void> pumpStrip(WidgetTester tester, Widget strip) async {
      usePhonePortrait(tester);
      await tester.pumpWidget(
        MaterialApp(
          theme: FidjuTheme.light(tablet: true),
          locale: const Locale('fr'),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          home: Scaffold(body: Padding(padding: const EdgeInsets.all(16), child: strip)),
        ),
      );
    }

    testWidgets('service : « Voir » ouvre l’écran, zone tactile de 48 dp au moins', (tester) async {
      int taps = 0;
      await pumpStrip(
        tester,
        OfflineStrip(message: fr.serviceOfflineBanner, onSee: () => taps++, seeLabel: fr.queueSee),
      );
      expect(find.text(fr.queueSee), findsOneWidget);
      expect(tester.getSize(find.byType(OfflineStrip)).height, greaterThanOrEqualTo(48));
      await tester.tap(find.text(fr.queueSee));
      await tester.tap(find.text(fr.serviceOfflineBanner));
      expect(taps, 2, reason: 'le bandeau entier est touchable');
    });

    testWidgets('course : « Voir » ouvre l’écran, zone tactile de 48 dp au moins', (tester) async {
      int taps = 0;
      await pumpStrip(
        tester,
        RideOfflineStrip(message: fr.rideOfflineBanner, onSee: () => taps++, seeLabel: fr.queueSee),
      );
      expect(tester.getSize(find.byType(RideOfflineStrip)).height, greaterThanOrEqualTo(48));
      await tester.tap(find.text(fr.queueSee));
      expect(taps, 1);
    });

    testWidgets('sans écran de file branché, le bandeau reste seulement informatif', (tester) async {
      await pumpStrip(tester, OfflineStrip(message: fr.serviceOfflineBanner));
      expect(find.text(fr.queueSee), findsNothing);
      expect(find.byType(InkWell), findsNothing);
    });
  });
}
