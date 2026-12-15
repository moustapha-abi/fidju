import 'package:chauffeur/features/offer/offer_format.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/cash_payment_screen.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_screen.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart';
import 'ride_fakes.dart';

/// Paiement Wave après la course, écrans du téléphone du chauffeur (L1-PAY-02, partie
/// mobile chauffeur 1) : « Paiement Wave en attente », « Paiement Wave refusé »,
/// « Course payée ».
///
/// L'anneau d'attente tourne sans fin : ces tests n'utilisent pas `pumpAndSettle`
/// (`settle: false`) et avancent le temps par `pump`.
void main() {
  final AppLocalizations fr = frTexts();
  const Duration interval = Duration(seconds: 5);

  Finder button(String label) => find.widgetWithText(RideButton, label);

  FakeRideGateway waitingGateway() => FakeRideGateway(ride: waveCompleted(deadline: demoDeadline));

  /// Le bouton est entièrement dans l'écran de 360 × 800, sans défilement.
  void expectVisible(WidgetTester tester, Finder finder, {double minHeight = 72}) {
    final Rect rect = tester.getRect(finder);
    expect(rect.top, greaterThanOrEqualTo(0));
    expect(rect.bottom, lessThanOrEqualTo(800));
    expect(rect.left, greaterThanOrEqualTo(0));
    expect(rect.right, lessThanOrEqualTo(360));
    expect(rect.height, greaterThanOrEqualTo(minHeight));
  }

  Color? fillOf(WidgetTester tester, Finder buttonFinder) {
    final TextButton inner = tester.widget<TextButton>(
      find.descendant(of: buttonFinder, matching: find.byType(TextButton)),
    );
    return inner.style?.backgroundColor?.resolve(<WidgetState>{});
  }

  group('« Paiement Wave en attente »', () {
    testWidgets('titre, montant dû du cœur, consigne et « Encaisser en espèces » en 96 dp blanc', (tester) async {
      await pumpRide(tester, waitingGateway(), settle: false);

      expect(find.text(fr.rideStatusCompleted), findsOneWidget);
      expect(find.text(fr.waveWaitingTitle), findsOneWidget);
      expect(find.text(fr.offerAmountLabel), findsOneWidget);
      expect(find.text(fr.offerAmountValue(formatXof(500))), findsOneWidget);
      expect(find.text(fr.waveWaitingText), findsOneWidget);
      expect(find.text(fr.waveWaitingOffline), findsNothing);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      // Le geste principal, 96 dp (ADR 0058), blanc et non jaune ; la déclaration « payé par
      // Wave » (#562) est offerte dessous, en bouton secondaire.
      expect(find.byType(RideButton), findsNWidgets(2));
      expect(button(fr.waveQrTitle), findsOneWidget);
      expect(button(fr.rideCollectCash), findsOneWidget);
      expectVisible(tester, button(fr.rideCollectCash), minHeight: 96);
      expect(fillOf(tester, button(fr.rideCollectCash)), FidjuColors.white);
    });

    testWidgets('aucun délai chiffré à l’écran : le délai est un paramètre du cœur', (tester) async {
      await pumpRide(tester, waitingGateway(), settle: false);

      expect(find.textContaining('minute'), findsNothing);
      expect(find.textContaining('seconde'), findsNothing);
      expect(find.textContaining('['), findsNothing);
      expect(find.textContaining('Délai'), findsNothing);
      expect(find.textContaining(RegExp(r'\d+\s*(min|s)\b')), findsNothing);
    });

    /// « Course terminée » (écran de course) avec l'encaissement en espèces du socle.
    Future<void> pumpFromRide(WidgetTester tester, FakeRideGateway rides, FakeCashGateway cash) async {
      usePhonePortrait(tester);
      final ProviderContainer container = cashContainer(cash, rides);
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: container,
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            theme: FidjuTheme.light(tablet: true),
            locale: const Locale('fr'),
            supportedLocales: AppLocalizations.supportedLocales,
            localizationsDelegates: AppLocalizations.localizationsDelegates,
            home: const RideScreen(rideId: demoRideId),
          ),
        ),
      );
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));
    }

    Future<void> openCash(WidgetTester tester, String label) async {
      await tester.tap(button(label));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pump(const Duration(milliseconds: 100));
    }

    testWidgets('« Encaisser en espèces » ouvre l’encaissement du montant dû', (tester) async {
      await pumpFromRide(tester, waitingGateway(), FakeCashGateway());

      await openCash(tester, fr.rideCollectCash);

      expect(find.byType(CashPaymentScreen), findsOneWidget);
      expect(find.text(fr.cashTitle), findsOneWidget);
      expect(button(fr.cashConfirm(fr.offerAmountValue(formatXof(500)))), findsOneWidget);
    });

    testWidgets('sans réseau : l’encaissement part en file une seule fois et l’attente Wave reste affichée', (tester) async {
      final FakeCashGateway cash = FakeCashGateway()
        ..answer = ((String rideId, int amountXof) => const CashQueued('k1'));
      await pumpFromRide(tester, waitingGateway(), cash);
      await openCash(tester, fr.rideCollectCash);

      final String confirm = fr.cashConfirm(fr.offerAmountValue(formatXof(500)));
      await tester.tap(button(confirm));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));

      expect(cash.recorded, hasLength(1));
      expect(cash.recorded.single.$2, 500);
      // Rien n'est payé tant que le cœur n'a pas répondu, et le geste ne se rejoue pas.
      expect(find.text(fr.cashQueuedTitle), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsNothing);
      expect(button(confirm), findsNothing);
      expect(cash.recorded, hasLength(1));
    });

    testWidgets('Wave payé pendant l’encaissement : la demande d’espèces se retire, la relecture a continué', (tester) async {
      final FakeRideGateway rides = waitingGateway();
      final FakeCashGateway cash = FakeCashGateway();
      await pumpFromRide(tester, rides, cash);
      await openCash(tester, fr.rideCollectCash);
      final String confirm = fr.cashConfirm(fr.offerAmountValue(formatXof(500)));
      expect(button(confirm), findsOneWidget);
      final int loads = rides.loaded.length;

      // Le passager paie avec Wave pendant que l'encaissement est ouvert.
      rides.ride = wavePaid();
      await tester.pump(interval);
      await tester.pump(const Duration(milliseconds: 100));

      expect(rides.loaded.length, greaterThan(loads));
      expect(find.byType(CashPaymentScreen), findsOneWidget);
      expect(find.text(fr.cashPaidAlreadyText), findsOneWidget);
      expect(button(confirm), findsNothing);
      expect(button(fr.cashAvailable), findsOneWidget);
      expect(find.textContaining('différent'), findsNothing);
      expect(cash.recorded, isEmpty);

      // « Je suis disponible » ferme l'encaissement.
      await tester.tap(button(fr.cashAvailable));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 500));
      expect(find.byType(CashPaymentScreen), findsNothing);
    });

    testWidgets('encaissement réussi puis retour Android : « Course payée », plus aucun geste de paiement', (tester) async {
      final FakeRideGateway rides = waitingGateway();
      final FakeCashGateway cash = FakeCashGateway();
      await pumpFromRide(tester, rides, cash);
      await openCash(tester, fr.rideCollectCash);
      await tester.tap(button(fr.cashConfirm(fr.offerAmountValue(formatXof(500)))));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));
      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(cash.recorded, hasLength(1));

      // Retour Android : l'écran se ferme sans passer par « Je suis disponible ».
      Navigator.of(tester.element(find.byType(CashPaymentScreen))).pop();
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 500));

      expect(find.byType(CashPaymentScreen), findsNothing);
      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(button(fr.rideCollectCash), findsNothing);
      expect(button(fr.waveQrTitle), findsNothing);
      expect(cash.recorded, hasLength(1));
    });

    testWidgets('Wave payé alors que l’encaissement est déjà en file : l’attente en file reste, rien n’est renvoyé', (tester) async {
      final FakeRideGateway rides = waitingGateway();
      final FakeCashGateway cash = FakeCashGateway()
        ..answer = ((String rideId, int amountXof) => const CashQueued('k1'));
      await pumpFromRide(tester, rides, cash);
      await openCash(tester, fr.rideCollectCash);
      await tester.tap(button(fr.cashConfirm(fr.offerAmountValue(formatXof(500)))));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));
      expect(find.text(fr.cashQueuedTitle), findsOneWidget);

      rides.ride = wavePaid();
      await tester.pump(interval);
      await tester.pump(const Duration(milliseconds: 100));

      expect(find.text(fr.cashQueuedTitle), findsOneWidget);
      expect(cash.recorded, hasLength(1));
    });

    testWidgets('sans réseau : l’attente reste, la carte dit que Wave ne peut pas confirmer, l’encaissement reste possible', (tester) async {
      final FakeRideGateway gateway = waitingGateway();
      await pumpRide(tester, gateway, settle: false, waveInterval: interval);

      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await tester.pump(interval);

      expect(find.text(fr.waveWaitingTitle), findsOneWidget);
      expect(find.text(fr.offerAmountValue(formatXof(500))), findsOneWidget);
      expect(find.text(fr.waveWaitingOffline), findsOneWidget);
      // Le texte de la carte tient lieu de bandeau : pas de doublon.
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      expect(button(fr.rideCollectCash), findsOneWidget);
      expectVisible(tester, button(fr.rideCollectCash), minHeight: 96);
      expect(tester.takeException(), isNull);

      // Retour du réseau : l'indication se retire.
      gateway.loadError = null;
      await tester.pump(interval);
      expect(find.text(fr.waveWaitingOffline), findsNothing);
      expect(find.text(fr.waveWaitingTitle), findsOneWidget);
    });

    testWidgets('montant dû absent : aucune carte de montant inventée, le geste reste', (tester) async {
      await pumpRide(
        tester,
        FakeRideGateway(ride: waveCompleted(deadline: demoDeadline, amountDueXof: null)),
        settle: false,
      );

      expect(find.text(fr.waveWaitingTitle), findsOneWidget);
      expect(find.textContaining('FCFA'), findsNothing);
      expect(button(fr.rideCollectCash), findsOneWidget);
    });

    testWidgets('texte à 130 % : aucune erreur de mise en page, bouton visible sans défiler', (tester) async {
      await pumpRide(tester, waitingGateway(), textScale: 1.3, settle: false);

      expect(find.text(fr.waveWaitingTitle), findsOneWidget);
      expectVisible(tester, button(fr.rideCollectCash), minHeight: 96);
      expect(tester.takeException(), isNull);
    });

    testWidgets('grand montant : le montant rétrécit au lieu de déborder', (tester) async {
      await pumpRide(
        tester,
        FakeRideGateway(ride: waveCompleted(deadline: demoDeadline, amountDueXof: 120000)),
        textScale: 1.3,
        settle: false,
      );

      expect(find.text(fr.offerAmountValue(formatXof(120000))), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

  });

  group('paiement confirmé', () {
    testWidgets('« Course payée » en direct, puis « Je suis disponible » revient à Disponible', (tester) async {
      final FakeRideGateway gateway = waitingGateway();
      int available = 0;
      await pumpRide(
        tester,
        gateway,
        settle: false,
        waveInterval: interval,
        onAvailable: () => available++,
      );
      expect(find.text(fr.waveWaitingTitle), findsOneWidget);

      gateway.ride = wavePaid();
      await tester.pump(interval);
      await tester.pump(const Duration(milliseconds: 100));

      expect(find.text(fr.waveWaitingTitle), findsNothing);
      expect(find.text(fr.rideStatusPaid), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(find.text(fr.offerAmountValue(formatXof(500))), findsOneWidget);
      // Aucune course à encaisser : le retour à Disponible, puis la porte secondaire
      // « Signaler le passager » (L1-SAF-02), rien d'autre.
      expect(button(fr.rideCollectCash), findsNothing);
      expect(find.byType(RideButton), findsNWidgets(2));
      expect(button(fr.reportEntry), findsOneWidget);
      expectVisible(tester, button(fr.cashAvailable));

      await tester.tap(button(fr.cashAvailable));
      await tester.pump();
      expect(available, 1);
    });

    testWidgets('course PAYEE trouvée à l’ouverture : l’écran « déjà payée » inchangé', (tester) async {
      await pumpRide(tester, FakeRideGateway(ride: wavePaid()), settle: false);

      expect(find.text(fr.ridePaidText), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsNothing);
      expect(find.byType(RideButton), findsNothing);
    });
  });

  group('paiement refusé, abandonné ou délai écoulé', () {
    testWidgets('refusé : « Encaisser 500 FCFA en espèces », jaune, 96 dp', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway(
        ride: waveCompleted(
          paymentStatus: RidePaymentStatus.failed,
          deadline: demoDeadline,
          revision: 6,
        ),
      );
      await pumpRide(tester, gateway, settle: false);

      final String label = fr.waveCollectAmount(fr.offerAmountValue(formatXof(500)));
      expect(find.text(fr.waveRefusedTitle), findsOneWidget);
      expect(find.text(fr.waveCashText), findsOneWidget);
      expect(find.text(fr.waveAbandonedTitle), findsNothing);
      expect(find.text(fr.waveNotReceivedTitle), findsNothing);
      expect(find.text(fr.waveWaitingTitle), findsNothing);
      expect(find.text(fr.offerAmountValue(formatXof(500))), findsOneWidget);
      expect(find.byType(RideButton), findsNWidgets(2));
      expect(button(fr.waveQrTitle), findsOneWidget);
      expect(button(label), findsOneWidget);
      expectVisible(tester, button(label), minHeight: 96);
      expect(fillOf(tester, button(label)), FidjuColors.yellow);
    });

    for (final RidePaymentStatus status in <RidePaymentStatus>[
      RidePaymentStatus.cancelled,
      RidePaymentStatus.expired,
    ]) {
      // Un test par valeur : deux ouvertures dans un même test réutiliseraient l'écran
      // déjà ouvert (même arbre, même course), sans nouvelle lecture.
      testWidgets('${status.wire} : « Paiement Wave abandonné », jamais « refusé »', (tester) async {
        await pumpRide(
          tester,
          FakeRideGateway(
            ride: waveCompleted(paymentStatus: status, deadline: demoDeadline, revision: 6),
          ),
          settle: false,
        );
        expect(find.text(fr.waveAbandonedTitle), findsOneWidget);
        expect(find.text(fr.waveRefusedTitle), findsNothing);
        expect(find.text(fr.waveWaitingTitle), findsNothing);
        expect(find.text(fr.waveCashText), findsOneWidget);
      });
    }

    testWidgets('l’attente devient « refusé » quand le cœur le dit', (tester) async {
      final FakeRideGateway gateway = waitingGateway();
      await pumpRide(tester, gateway, settle: false, waveInterval: interval);
      expect(find.text(fr.waveWaitingTitle), findsOneWidget);

      gateway.ride = waveCompleted(
        paymentStatus: RidePaymentStatus.failed,
        deadline: demoDeadline,
        revision: 6,
      );
      await tester.pump(interval);
      await tester.pump(const Duration(milliseconds: 100));

      expect(find.text(fr.waveRefusedTitle), findsOneWidget);
      expect(button(fr.waveCollectAmount(fr.offerAmountValue(formatXof(500)))), findsOneWidget);
    });

    testWidgets('délai écoulé (échéance du cœur) : l’encaissement en espèces est proposé', (tester) async {
      DateTime now = demoNow;
      final FakeRideGateway gateway = waitingGateway();
      await pumpRide(tester, gateway, settle: false, clock: () => now, waveInterval: interval);
      expect(find.text(fr.waveWaitingTitle), findsOneWidget);

      now = demoDeadline;
      await tester.pump(const Duration(minutes: 10));
      await tester.pump(const Duration(milliseconds: 100));

      // Le cœur n'a rien refusé : titre neutre.
      expect(find.text(fr.waveNotReceivedTitle), findsOneWidget);
      expect(find.text(fr.waveRefusedTitle), findsNothing);
      expect(find.text(fr.waveAbandonedTitle), findsNothing);
      expect(find.text(fr.waveWaitingTitle), findsNothing);
      expect(button(fr.waveCollectAmount(fr.offerAmountValue(formatXof(500)))), findsOneWidget);
    });

    testWidgets('délai écoulé sans réseau : la consigne n’affirme rien sur le paiement', (tester) async {
      DateTime now = demoNow;
      final FakeRideGateway gateway = waitingGateway();
      await pumpRide(tester, gateway, settle: false, clock: () => now, waveInterval: interval);

      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      now = demoDeadline;
      await tester.pump(const Duration(minutes: 10));
      await tester.pump(const Duration(milliseconds: 100));

      expect(find.text(fr.waveNotReceivedTitle), findsOneWidget);
      expect(find.text(fr.waveFallbackOffline), findsOneWidget);
      expect(find.text(fr.waveWaitingOffline), findsNothing);
      expect(find.textContaining('confirmation de Wave'), findsNothing);
    });

    testWidgets('sans réseau : l’écran de repli en espèces reste affiché', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway(
        ride: waveCompleted(
          paymentStatus: RidePaymentStatus.failed,
          deadline: demoDeadline,
          revision: 6,
        ),
      );
      await pumpRide(tester, gateway, settle: false, waveInterval: interval);

      gateway.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      await tester.pump(interval);

      expect(find.text(fr.waveRefusedTitle), findsOneWidget);
      expect(find.text(fr.waveFallbackOffline), findsOneWidget);
      expect(find.text(fr.waveWaitingOffline), findsNothing);
      expect(button(fr.waveCollectAmount(fr.offerAmountValue(formatXof(500)))), findsOneWidget);
    });

    testWidgets('texte à 130 % : aucune erreur de mise en page', (tester) async {
      await pumpRide(
        tester,
        FakeRideGateway(
          ride: waveCompleted(
            paymentStatus: RidePaymentStatus.failed,
            deadline: demoDeadline,
            revision: 6,
          ),
        ),
        textScale: 1.3,
        settle: false,
      );

      expect(tester.takeException(), isNull);
      expectVisible(
        tester,
        button(fr.waveCollectAmount(fr.offerAmountValue(formatXof(500)))),
        minHeight: 96,
      );
    });
  });

  group('arrêt de la relecture avec l’écran', () {
    testWidgets('sortie de l’écran : plus aucune relecture du cœur', (tester) async {
      final FakeRideGateway gateway = waitingGateway();
      await pumpRide(tester, gateway, settle: false, waveInterval: interval);
      await tester.pump(interval);
      final int loads = gateway.loaded.length;

      // L'écran de la course quitte l'arbre (« Je suis disponible », retour à l'accueil).
      await tester.pumpWidget(const SizedBox());
      await tester.pump(interval * 6);

      expect(gateway.loaded, hasLength(loads));
    });

    testWidgets('arrière-plan : relecture suspendue, reprise au retour de l’app', (tester) async {
      final FakeRideGateway gateway = waitingGateway();
      await pumpRide(tester, gateway, settle: false, waveInterval: interval);
      final int loads = gateway.loaded.length;

      for (final AppLifecycleState step in <AppLifecycleState>[
        AppLifecycleState.inactive,
        AppLifecycleState.hidden,
        AppLifecycleState.paused,
      ]) {
        tester.binding.handleAppLifecycleStateChanged(step);
      }
      await tester.pump(interval * 6);
      expect(gateway.loaded, hasLength(loads));

      for (final AppLifecycleState step in <AppLifecycleState>[
        AppLifecycleState.hidden,
        AppLifecycleState.inactive,
        AppLifecycleState.resumed,
      ]) {
        tester.binding.handleAppLifecycleStateChanged(step);
      }
      await tester.pump();
      expect(gateway.loaded, hasLength(loads + 1));
      await tester.pump(interval);
      expect(gateway.loaded, hasLength(loads + 2));
    });
  });

  group('autres modes de paiement', () {
    testWidgets('course TERMINEE en espèces : l’écran « Course terminée » habituel', (tester) async {
      await pumpRide(tester, FakeRideGateway(ride: completedRide()));

      expect(find.text(fr.rideCompletedText), findsOneWidget);
      expect(find.text(fr.waveWaitingTitle), findsNothing);
      expect(fillOf(tester, button(fr.rideCollectCash)), FidjuColors.yellow);
    });
  });
}
