import 'dart:async';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/features/offer/offer_host.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/offer/widgets/offer_outcome_notice.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/semantics.dart' show SemanticsNode;
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart' as rd show FakeRideGateway;
import '../service/service_fakes.dart' as svc show FakeShiftGateway, demoShift, pumpService;
import 'offer_fakes.dart';

/// État du réseau dont le test fait varier le retour.
class ControlledNetwork implements NetworkStatus {
  final StreamController<bool> changes = StreamController<bool>.broadcast();

  @override
  Future<bool> get isOnline async => true;

  @override
  Stream<bool> get onlineChanges => changes.stream;
}

/// Branchement de la course proposée à l'écran Disponible, par rattrapage (L1-DSP-01,
/// partie chauffeur 2) : lecture à l'affichage, à la reprise de l'app et au retour du
/// réseau ; acceptation vers l'écran de la course ; message de fin seul, sans bouton,
/// puis retour automatique.
void main() {
  final AppLocalizations fr = frTexts();

  late DateTime now;
  late FakeOfferGateway offers;
  late rd.FakeRideGateway rides;

  setUp(() {
    now = demoNow;
    offers = FakeOfferGateway();
    rides = rd.FakeRideGateway();
  });

  List<Override> extra() => <Override>[
    offerClockProvider.overrideWithValue(() => now),
    offerTimerFactoryProvider.overrideWithValue(
      (Duration period, void Function(Timer timer) callback) => FakeTimer(),
    ),
    rideGatewayProvider.overrideWithValue(rides),
    rideClockProvider.overrideWithValue(() => demoNow),
  ];

  Future<void> settle(WidgetTester tester) async {
    await tester.runAsync(() => Future<void>.delayed(Duration.zero));
    await tester.pumpAndSettle();
  }

  /// Écran de service avec un service déjà ouvert : « Disponible ».
  Future<ProviderContainer> pumpAvailable(
    WidgetTester tester, {
    NetworkStatus? network,
    double textScale = 1.0,
  }) async {
    final ProviderContainer container = await svc.pumpService(
      tester,
      svc.FakeShiftGateway(context: ServiceContext(openShift: svc.demoShift())),
      offers: offers,
      network: network,
      extra: extra(),
      textScale: textScale,
    );
    await settle(tester);
    return container;
  }

  Finder button(String label) => find.widgetWithText(TextButton, label);

  group('à l\'affichage de Disponible', () {
    testWidgets('une proposition trouvée ouvre l\'écran « Course proposée »', (tester) async {
      await pumpAvailable(tester);

      expect(find.text(fr.offerTitle), findsOneWidget);
      expect(find.text('Boucotte, près de la pharmacie'), findsOneWidget);
      expect(button(fr.offerAccept), findsOneWidget);
      expect(button(fr.offerDecline), findsOneWidget);
      expect(find.text(fr.serviceAvailableTitle), findsNothing);
      expect(offers.loadCount, greaterThanOrEqualTo(1));
    });

    testWidgets('aucune proposition (204) : Disponible reste inchangé', (tester) async {
      offers.current = null;

      await pumpAvailable(tester);

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.serviceAvailableWaiting), findsOneWidget);
      expect(find.text(fr.offerTitle), findsNothing);
      expect(find.byType(OfferOutcomeNotice), findsNothing);
      expect(find.text(fr.offerNone), findsNothing);
      expect(find.byType(TextButton), findsNWidgets(2), reason: 'course hélée et fermeture');
    });

    testWidgets('lecture impossible (sans réseau, 5xx, 401, 403) : message et « Actualiser » sur Disponible', (tester) async {
      final Map<String, Object> cases = <String, Object>{
        fr.offerLoadFailedOffline: const NetworkUnavailable(NetworkFailure.unreachable),
        fr.offerLoadFailed: const ApiProblem(status: 503),
        fr.offerNoticeSession: const ApiProblem(status: 401),
        fr.offerNoticeForbidden: const ApiProblem(status: 403),
      };
      for (final MapEntry<String, Object> entry in cases.entries) {
        offers = FakeOfferGateway()
          ..current = null
          ..loadError = entry.value;

        await pumpAvailable(tester);

        expect(find.text(fr.serviceAvailableTitle), findsOneWidget, reason: entry.key);
        expect(find.text(entry.key), findsOneWidget, reason: entry.key);
        expect(button(fr.offerRefresh), findsOneWidget, reason: entry.key);
        expect(tester.widget<TextButton>(button(fr.offerRefresh)).onPressed, isNotNull);
        expect(tester.getSize(button(fr.offerRefresh)).height, greaterThanOrEqualTo(48));
        expect(find.byType(OfferOutcomeNotice), findsNothing, reason: entry.key);
        expect(find.text(fr.offerNoticeRetryWait), findsNothing, reason: entry.key);
      }
    });

    testWidgets('« Actualiser » relit le cœur puis affiche la proposition', (tester) async {
      offers.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await pumpAvailable(tester);
      expect(find.text(fr.offerLoadFailedOffline), findsOneWidget);
      final int reads = offers.loadCount;

      offers.loadError = null;
      await tester.tap(button(fr.offerRefresh));
      await settle(tester);

      expect(offers.loadCount, reads + 1);
      expect(find.text(fr.offerTitle), findsOneWidget);
      expect(find.text(fr.offerLoadFailedOffline), findsNothing);
    });

    testWidgets('« Actualiser » après un 401 : nouvelle lecture, puis Disponible sans message', (tester) async {
      offers
        ..current = null
        ..loadError = const ApiProblem(status: 401);
      await pumpAvailable(tester);
      expect(find.text(fr.offerNoticeSession), findsOneWidget);
      final int reads = offers.loadCount;

      offers.loadError = null;
      await tester.tap(button(fr.offerRefresh));
      await settle(tester);

      expect(offers.loadCount, reads + 1);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.offerNoticeSession), findsNothing);
      expect(button(fr.offerRefresh), findsNothing);
    });

    testWidgets('Retry-After en cours : « Actualiser » inactif, raison écrite, puis actif', (tester) async {
      offers
        ..current = null
        ..loadError = const ApiProblem(status: 429, retryAfter: Duration(seconds: 30));
      final ProviderContainer container = await pumpAvailable(tester);

      expect(find.text(fr.offerNoticeRetryWait), findsOneWidget);
      expect(tester.widget<TextButton>(button(fr.offerRefresh)).onPressed, isNull);
      final int reads = offers.loadCount;
      await tester.tap(button(fr.offerRefresh), warnIfMissed: false);
      await settle(tester);
      expect(offers.loadCount, reads, reason: 'inactif : aucune lecture');

      offers
        ..loadError = null
        // Échéance au-delà du délai d'attente : la proposition est encore ouverte à la relecture.
        ..current = CurrentOffer(
          offer: demoOffer(
            extra: <String, Object?>{
              'expiresAt': demoNow.add(const Duration(minutes: 5)).toIso8601String(),
            },
          ),
        );
      now = demoNow.add(const Duration(seconds: 31));
      container.read(offerControllerProvider.notifier).tick();
      await settle(tester);

      expect(find.text(fr.offerNoticeRetryWait), findsNothing);
      expect(tester.widget<TextButton>(button(fr.offerRefresh)).onPressed, isNotNull);
      await tester.tap(button(fr.offerRefresh));
      await settle(tester);
      expect(offers.loadCount, reads + 1);
      expect(find.text(fr.offerTitle), findsOneWidget);
    });

    testWidgets('acceptation en suspens : pas de message de lecture, l\'écran de la proposition reste', (tester) async {
      await pumpAvailable(tester);
      offers.acceptResults.add(const OfferAnswerRetry(offline: true));
      await tester.tap(button(fr.offerAccept));
      await settle(tester);
      expect(find.text(fr.offerAcceptPendingOffline), findsOneWidget);

      offers.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await settle(tester);

      expect(find.text(fr.offerTitle), findsOneWidget);
      expect(find.text(fr.offerLoadFailedOffline), findsNothing);
      expect(find.text(fr.serviceAvailableTitle), findsNothing);
    });
  });

  group('rattrapage', () {
    testWidgets('à la reprise de l\'app au premier plan', (tester) async {
      offers.current = null;
      await pumpAvailable(tester);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);

      offers.current = CurrentOffer(offer: demoOffer());
      for (final AppLifecycleState step in <AppLifecycleState>[
        AppLifecycleState.inactive,
        AppLifecycleState.hidden,
        AppLifecycleState.paused,
        AppLifecycleState.hidden,
        AppLifecycleState.inactive,
        AppLifecycleState.resumed,
      ]) {
        tester.binding.handleAppLifecycleStateChanged(step);
      }
      await settle(tester);

      expect(find.text(fr.offerTitle), findsOneWidget);
    });

    testWidgets('au retour du réseau', (tester) async {
      offers.current = null;
      final ControlledNetwork network = ControlledNetwork();
      addTearDown(network.changes.close);
      await pumpAvailable(tester, network: network);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);

      offers.current = CurrentOffer(offer: demoOffer());
      network.changes.add(false);
      await settle(tester);
      expect(find.text(fr.offerTitle), findsNothing, reason: 'la perte du réseau ne lit rien');
      network.changes.add(true);
      await settle(tester);

      expect(find.text(fr.offerTitle), findsOneWidget);
    });

    testWidgets('aucune lecture périodique : sans événement, le cœur n\'est plus lu', (tester) async {
      offers.current = null;
      await pumpAvailable(tester);
      final int reads = offers.loadCount;

      await tester.pump(const Duration(minutes: 10));
      await settle(tester);

      expect(offers.loadCount, reads);
    });
  });

  group('contrôleur recréé pendant que l\'hôte reste affiché', () {
    testWidgets('reprise de l\'app, retour du réseau et minuterie du message suivent le nouveau', (tester) async {
      offers.current = null;
      final ControlledNetwork network = ControlledNetwork();
      addTearDown(network.changes.close);
      final ProviderContainer container = await pumpAvailable(tester, network: network);

      container.invalidate(offerControllerProvider);
      await settle(tester);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);

      offers.current = CurrentOffer(offer: demoOffer());
      network.changes.add(true);
      await settle(tester);
      expect(find.text(fr.offerTitle), findsOneWidget);

      container.invalidate(offerControllerProvider);
      await settle(tester);
      expect(tester.takeException(), isNull);
    });

    testWidgets('le message de fin se retire avec le contrôleur recréé', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      await tester.tap(button(fr.offerDecline));
      await settle(tester);
      expect(find.byType(OfferOutcomeNotice), findsOneWidget);

      container.invalidate(offerControllerProvider);
      await settle(tester);
      await tester.pump(offerNoticeDuration);
      await settle(tester);

      expect(tester.takeException(), isNull);
      expect(find.byType(OfferOutcomeNotice), findsNothing);
    });
  });

  group('acceptation', () {
    testWidgets('« Accepter » ouvre l\'écran de la course rendue par le cœur', (tester) async {
      await pumpAvailable(tester);

      await tester.tap(button(fr.offerAccept));
      await settle(tester);

      expect(offers.accepts.length, 1);
      expect(rides.loaded, <String>[demoRideId]);
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(find.text(fr.offerTitle), findsNothing);
      expect(find.text(fr.serviceAvailableTitle), findsNothing);
    });
  });

  group('fin de proposition : message seul sur Disponible, puis retour automatique', () {
    /// Vérifie le message, l'absence de « Retour » et de tout bouton en plus, puis le
    /// retour automatique à la fin de [offerNoticeDuration].
    Future<void> expectNoticeThenBack(WidgetTester tester, String message) async {
      expect(find.text(message), findsOneWidget);
      expect(find.byType(OfferOutcomeNotice), findsOneWidget);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text('Retour'), findsNothing);
      expect(find.byType(TextButton), findsNWidgets(2), reason: 'course hélée et fermeture seulement');
      expect(button(fr.offerAccept), findsNothing);

      await tester.pump(offerNoticeDuration - const Duration(seconds: 1));
      expect(find.text(message), findsOneWidget, reason: 'le message reste affiché');

      await tester.pump(const Duration(seconds: 1));
      await settle(tester);
      expect(find.text(message), findsNothing);
      expect(find.byType(OfferOutcomeNotice), findsNothing);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.offerTitle), findsNothing, reason: 'la même proposition ne revient pas');
    }

    testWidgets('refusée', (tester) async {
      await pumpAvailable(tester);

      await tester.tap(button(fr.offerDecline));
      await settle(tester);

      expect(offers.declines.length, 1);
      await expectNoticeThenBack(tester, fr.offerOutcomeDeclined);
    });

    testWidgets('délai écoulé', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);

      now = demoNow.add(demoWindow + const Duration(seconds: 1));
      container.read(offerControllerProvider.notifier).tick();
      await settle(tester);

      expect(offers.accepts, isEmpty);
      expect(offers.declines, isEmpty);
      await expectNoticeThenBack(tester, fr.offerOutcomeExpired);
    });

    testWidgets('plus disponible (déjà traitée)', (tester) async {
      offers.acceptResults.add(const OfferAnswerRefused(OfferFailure.alreadyAnswered));
      await pumpAvailable(tester);

      await tester.tap(button(fr.offerAccept));
      await settle(tester);

      await expectNoticeThenBack(tester, fr.offerOutcomeUnavailable);
    });

    testWidgets('le message est aussi retiré si le cœur ne rend plus rien (204)', (tester) async {
      await pumpAvailable(tester);
      await tester.tap(button(fr.offerDecline));
      await settle(tester);
      offers.current = null;

      await tester.pump(offerNoticeDuration);
      await settle(tester);

      expect(find.byType(OfferOutcomeNotice), findsNothing);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    });

    testWidgets('texte à 200 % : le message de fin est entier, rien n\'est coupé', (tester) async {
      await pumpAvailable(tester, textScale: 2.0);
      await tester.tap(button(fr.offerDecline));
      await settle(tester);

      expect(find.text(fr.offerOutcomeDeclined), findsOneWidget);
      // Le bandeau grandit avec son texte : il n'est pas rogné par la zone centrale, qui
      // défile (le bloc vert est atteignable).
      await tester.ensureVisible(find.text(fr.serviceAvailableTitle));
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.text(fr.offerOutcomeDeclined));
      await tester.pumpAndSettle();
      final Rect notice = tester.getRect(find.byType(OfferOutcomeNotice));
      final Rect text = tester.getRect(find.text(fr.offerOutcomeDeclined));
      expect(notice.contains(text.topLeft) && notice.contains(text.bottomRight), isTrue);
      expect(tester.takeException(), isNull);
      await tester.pump(offerNoticeDuration);
      await settle(tester);
    });

    testWidgets('texte à 200 % : « Actualiser » reste atteignable et touchable après défilement', (tester) async {
      offers
        ..current = null
        ..loadError = const ApiProblem(status: 429, retryAfter: Duration(seconds: 30));
      final ProviderContainer container = await pumpAvailable(tester, textScale: 2.0);

      expect(find.text(fr.offerLoadFailed), findsOneWidget);
      expect(find.text(fr.offerNoticeRetryWait), findsOneWidget);
      await tester.ensureVisible(button(fr.offerRefresh));
      await tester.pumpAndSettle();
      final Rect refresh = tester.getRect(button(fr.offerRefresh));
      expect(refresh.top, greaterThanOrEqualTo(0));
      expect(refresh.bottom, lessThanOrEqualTo(800));
      expect(tester.getSize(button(fr.offerRefresh)).height, greaterThanOrEqualTo(48));
      expect(tester.takeException(), isNull);

      // Délai écoulé : « Actualiser » devient actif et se touche une fois défilé jusqu'à lui.
      offers
        ..loadError = null
        // Échéance au-delà du délai d'attente : la proposition est encore ouverte à la relecture.
        ..current = CurrentOffer(
          offer: demoOffer(
            extra: <String, Object?>{
              'expiresAt': demoNow.add(const Duration(minutes: 5)).toIso8601String(),
            },
          ),
        );
      now = demoNow.add(const Duration(seconds: 31));
      container.read(offerControllerProvider.notifier).tick();
      await settle(tester);
      await tester.ensureVisible(button(fr.offerRefresh));
      await tester.pumpAndSettle();
      final int reads = offers.loadCount;
      await tester.tap(button(fr.offerRefresh));
      await settle(tester);
      expect(offers.loadCount, reads + 1);
      expect(tester.takeException(), isNull);
    });

    testWidgets('la raison d\'attente est alignée sur la colonne de texte, dans la région vive', (tester) async {
      offers
        ..current = null
        ..loadError = const ApiProblem(status: 429, retryAfter: Duration(seconds: 30));
      final SemanticsHandle handle = tester.ensureSemantics();
      await pumpAvailable(tester);

      expect(
        tester.getTopLeft(find.text(fr.offerNoticeRetryWait)).dx,
        tester.getTopLeft(find.text(fr.offerLoadFailed)).dx,
      );
      final SemanticsNode node = tester.getSemantics(find.text(fr.offerNoticeRetryWait));
      expect(node.label, contains(fr.offerNoticeRetryWait));
      expect(node.label, contains(fr.offerLoadFailed));
      handle.dispose();
    });

    test('la durée est une constante unique, de quelques secondes', () {
      expect(offerNoticeDuration, const Duration(seconds: 6));
    });
  });
}
