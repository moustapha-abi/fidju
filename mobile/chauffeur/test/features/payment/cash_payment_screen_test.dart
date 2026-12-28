import 'dart:async';

import 'package:chauffeur/features/offer/offer_format.dart';
import 'package:chauffeur/features/payment/cash_controller.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/cash_models.dart';
import 'package:chauffeur/features/payment/cash_payment_screen.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_screen.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart';
import 'cash_fakes.dart';
import 'wave_qr_fakes.dart' show FakeWaveQrGateway;

/// Écrans « Encaissement en espèces » et « Course payée » (L1-PAY-01, partie chauffeur 1).
void main() {
  final AppLocalizations fr = frTexts();

  Finder button(String label) => find.widgetWithText(RideButton, label);

  String xof(int amount) => fr.offerAmountValue(formatXof(amount));

  /// Le bouton est entièrement dans l'écran de 360 × 800, sans défilement.
  void expectVisibleWithoutScrolling(WidgetTester tester, Finder finder, {double minHeight = 72}) {
    final Rect rect = tester.getRect(finder);
    expect(rect.top, greaterThanOrEqualTo(0));
    expect(rect.bottom, lessThanOrEqualTo(800));
    expect(rect.left, greaterThanOrEqualTo(0));
    expect(rect.right, lessThanOrEqualTo(360));
    expect(rect.height, greaterThanOrEqualTo(minHeight));
  }

  FakeCashGateway queuedGateway() =>
      FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1');

  Future<void> confirm(WidgetTester tester, int amount) async {
    await tester.tap(button(fr.cashConfirm(xof(amount))));
    await tester.pumpAndSettle();
  }

  group('« Encaissement en espèces »', () {
    testWidgets('montant dû en grand, « Confirmer … encaissés » en 96 dp visible sans défiler', (tester) async {
      await pumpCash(tester, FakeCashGateway());

      expect(find.text(fr.rideStatusCompleted), findsOneWidget);
      expect(find.text(fr.cashTitle), findsOneWidget);
      expect(find.text(fr.offerAmountLabel), findsOneWidget);
      expect(find.text(xof(500)), findsOneWidget);
      expect(button(fr.cashConfirm(xof(500))), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.cashConfirm(xof(500))), minHeight: 96);
      // Le seul geste de cette partie : ni montant différent, ni motif, ni Wave.
      expect(find.byType(RideButton), findsOneWidget);
      expect(find.textContaining('différent'), findsNothing);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
    });

    testWidgets('le montant affiché est celui du cœur, avec séparateur de milliers', (tester) async {
      await pumpCash(tester, FakeCashGateway(), ride: completedRide(amount: 1400));

      expect(find.text(xof(1400)), findsOneWidget);
      expect(button(fr.cashConfirm(xof(1400))), findsOneWidget);
    });

    testWidgets('confirmation : montant dû exact envoyé, puis « Course payée » en espèces', (tester) async {
      final FakeCashGateway cash = FakeCashGateway();
      await pumpCash(tester, cash);

      await confirm(tester, 500);

      expect(cash.recorded.single, (demoRideId, 500, demoNow));
      expect(find.text(fr.rideStatusPaid), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(find.text(fr.offerPaymentCash), findsOneWidget);
      expect(find.text(xof(500)), findsOneWidget);
      expect(button(fr.cashAvailable), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.cashAvailable));
      expect(find.text(fr.cashTitle), findsNothing);
      expect(find.textContaining('Confirmer'), findsNothing);
    });

    testWidgets('« Je suis disponible » rend la main à l’appelant', (tester) async {
      int available = 0;
      await pumpCash(tester, FakeCashGateway(), onAvailable: () => available++);
      await confirm(tester, 500);

      await tester.tap(button(fr.cashAvailable));
      await tester.pump();

      expect(available, 1);
    });

    testWidgets('envoi en cours : geste inactif, un seul envoi', (tester) async {
      final FakeCashGateway cash = FakeCashGateway()..gate = Completer<void>();
      await pumpCash(tester, cash);

      await tester.tap(button(fr.cashConfirm(xof(500))));
      await tester.pump(const Duration(milliseconds: 400));

      expect(find.text(fr.cashConfirmSending), findsOneWidget);
      final RideButton sending = tester.widget<RideButton>(button(fr.cashConfirmSending));
      expect(sending.onPressed, isNull);
      expect(sending.busy, isTrue);
      await tester.tap(button(fr.cashConfirmSending), warnIfMissed: false);
      await tester.pump();
      expect(cash.recorded, hasLength(1));

      cash.gate!.complete();
      await tester.pumpAndSettle();
      expect(find.text(fr.cashPaidTitle), findsOneWidget);
    });
  });

  group('un seul paiement en file par course', () {
    testWidgets('déclaration Wave déjà en file : état dédié, sans geste d’encaissement', (tester) async {
      final FakeCashGateway cash = FakeCashGateway();
      await pumpCash(tester, cash, waveQr: FakeWaveQrGateway()..pending = 'w1');

      expect(find.text(fr.cashWaveQueuedTitle), findsOneWidget);
      expect(find.text(fr.cashWaveQueuedText), findsOneWidget);
      expect(button(fr.cashConfirm(xof(500))), findsNothing);
      expect(button(fr.cashAvailable), findsOneWidget);
      expect(button(fr.rideRefresh), findsOneWidget);
      expect(cash.recorded, isEmpty);
    });
  });

  group('sans réseau', () {
    testWidgets('en file : pastille « Payée · en file », « pas encore reçu par FIDJU », jamais « Course payée »', (tester) async {
      final FakeCashGateway cash = queuedGateway();
      await pumpCash(tester, cash, network: FakeNetworkStatus()..online = false);

      await confirm(tester, 500);

      expect(find.text(fr.rideOfflineBanner), findsOneWidget);
      expect(find.text(fr.cashQueuedTitle), findsOneWidget);
      expect(find.text(fr.cashQueuedNotPaid), findsOneWidget);
      // Texte exact du prototype (d.paye.fileTexteEsp), formule unique (proposition 63, option A).
      expect(
        fr.cashQueuedNotPaid,
        'Encaissement enregistré sur le téléphone. Il partira seul dès que possible. Gardez le téléphone allumé.',
      );
      expect(find.text(fr.offerPaymentCash), findsOneWidget);
      expect(find.text(xof(500)), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsNothing);
      expect(find.text(fr.rideStatusPaid), findsNothing);
      // Choix C (PR 564) : même pastille que la déclaration Wave en file, titre
      // « pas encore reçu par FIDJU », jamais « Course payée ».
      expect(find.text(fr.waveQrQueuedPill), findsOneWidget);
      expect(find.text(fr.cashQueuedTitle), findsOneWidget);
      expect(fr.cashQueuedTitle, 'Encaissement en file, pas encore reçu par FIDJU');
      expect(find.text('Course payée'), findsNothing);
      // Hors réseau : « Je suis disponible » reste actif, « Actualiser » est inactif
      // (le bandeau donne la raison) et passe en secondaire sous le geste principal.
      expect(button(fr.cashAvailable), findsOneWidget);
      expect(tester.widget<RideButton>(button(fr.cashAvailable)).onPressed, isNotNull);
      expect(button(fr.rideRefresh), findsOneWidget);
      expect(tester.widget<RideButton>(button(fr.rideRefresh)).onPressed, isNull);
      expect(tester.widget<RideButton>(button(fr.rideRefresh)).secondary, isTrue);
      expect(find.textContaining('Confirmer'), findsNothing);
      expect(cash.recorded, hasLength(1));
    });

    testWidgets('résultat tardif de la même clé : « Course payée »', (tester) async {
      final FakeCashGateway cash = queuedGateway();
      await pumpCash(tester, cash);
      await confirm(tester, 500);

      cash.emit('autre', CashDone(demoPayment()));
      await tester.pumpAndSettle();
      expect(find.text(fr.cashQueuedTitle), findsOneWidget);

      cash.emit('k1', CashDone(demoPayment()));
      await tester.pumpAndSettle();

      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      expect(button(fr.cashAvailable), findsOneWidget);
    });

    testWidgets('écran recréé avec un encaissement en file : retrouvé, aucun nouveau geste', (tester) async {
      final FakeCashGateway cash = FakeCashGateway()..pending = 'k1';
      await pumpCash(tester, cash);

      expect(find.text(fr.cashQueuedTitle), findsOneWidget);
      expect(find.textContaining('Confirmer'), findsNothing);
      expect(cash.recorded, isEmpty);
    });

    testWidgets('« Actualiser » sans réseau : l’attente reste, la lecture manquée est dite', (tester) async {
      final FakeRideGateway rides = FakeRideGateway(ride: completedRide());
      final ProviderContainer container = await pumpCash(tester, queuedGateway(), rides: rides, network: FakeNetworkStatus()..online = false);
      await confirm(tester, 500);
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      // Le bouton est inactif hors réseau : la relecture est lancée par le contrôleur.
      await container.read(cashControllerProvider.notifier).refresh();
      await tester.pumpAndSettle();

      expect(find.text(fr.cashQueuedTitle), findsOneWidget);
      expect(find.text(fr.rideFailureNetwork), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsNothing);
    });

    testWidgets('retour du réseau : bandeau retiré, « Actualiser » actif, course relue, aucun second envoi', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      final FakeCashGateway cash = queuedGateway();
      final FakeRideGateway rides = FakeRideGateway(ride: completedRide());
      await pumpCash(tester, cash, rides: rides, network: network);
      await confirm(tester, 500);
      expect(find.text(fr.rideOfflineBanner), findsOneWidget);
      expect(tester.widget<RideButton>(button(fr.rideRefresh)).onPressed, isNull);

      network.changes.add(true);
      await tester.pumpAndSettle();

      expect(find.text(fr.rideOfflineBanner), findsNothing);
      expect(tester.widget<RideButton>(button(fr.rideRefresh)).onPressed, isNotNull);
      // Une lecture à l'ouverture, une à la relecture.
      expect(rides.loaded, <String>[demoRideId, demoRideId]);
      expect(cash.recorded, hasLength(1));
      expect(find.text(fr.cashQueuedTitle), findsOneWidget);
    });

    testWidgets('en file avec le réseau présent (aucun événement) : « Actualiser » actif, sortie de file à refaire', (tester) async {
      final FakeCashGateway cash = queuedGateway();
      await pumpCash(tester, cash);
      await confirm(tester, 500);

      expect(find.text(fr.rideOfflineBanner), findsNothing);
      expect(tester.widget<RideButton>(button(fr.rideRefresh)).onPressed, isNotNull);

      cash.pending = null;
      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();

      expect(find.text(fr.cashExpiredTitle), findsOneWidget);
    });

    testWidgets('encaissement sorti de la file sans résultat : à refaire, jamais payé', (tester) async {
      final FakeCashGateway cash = queuedGateway();
      final ProviderContainer container = await pumpCash(tester, cash);
      await confirm(tester, 500);
      cash.pending = null;

      await container.read(cashControllerProvider.notifier).refresh();
      await tester.pumpAndSettle();

      expect(find.text(fr.cashExpiredTitle), findsOneWidget);
      expect(find.text(fr.cashExpiredText), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsNothing);
      expect(button(fr.cashConfirm(xof(500))), findsOneWidget);
    });
  });

  group('course payée après un encaissement non pris en compte', () {
    testWidgets('le geste d’encaissement disparaît, l’état « Course payée » s’affiche', (tester) async {
      final FakeCashGateway cash = queuedGateway();
      final ProviderContainer container = await pumpCash(tester, cash);
      await confirm(tester, 500);
      cash.pending = null;
      await container.read(cashControllerProvider.notifier).refresh();
      await tester.pumpAndSettle();
      expect(find.text(fr.cashExpiredTitle), findsOneWidget);
      expect(button(fr.cashConfirm(xof(500))), findsOneWidget);

      container
          .read(cashControllerProvider.notifier)
          .ridePaidElsewhere(completedRide(status: RideStatus.paid, revision: 6));
      await tester.pumpAndSettle();

      expect(find.text(fr.cashExpiredTitle), findsNothing);
      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(find.text(fr.cashPaidAlreadyText), findsOneWidget);
      expect(find.textContaining('Confirmer'), findsNothing);
      expect(button(fr.cashAvailable), findsOneWidget);
    });
  });

  group('refus', () {
    testWidgets('course déjà payée : état payé sans erreur, ni mode ni montant affirmés', (tester) async {
      final FakeCashGateway cash = FakeCashGateway()
        ..answer = (String _, int _) => const CashRefused(CashFailure.alreadyCompleted);
      await pumpCash(tester, cash);

      await confirm(tester, 500);

      expect(find.text(fr.rideStatusPaid), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(find.text(fr.cashPaidAlreadyText), findsOneWidget);
      expect(find.text(fr.cashRefusedTitle), findsNothing);
      expect(find.text(fr.offerPaymentCash), findsNothing);
      expect(find.textContaining('FCFA'), findsNothing);
      expect(button(fr.cashAvailable), findsOneWidget);
    });

    testWidgets('remise de caisse déjà validée : message clair, gestionnaire de flotte, référence', (tester) async {
      final FakeCashGateway cash = FakeCashGateway()
        ..answer = (String _, int _) =>
            const CashRefused(CashFailure.handoverValidated, traceId: 'T-1');
      await pumpCash(tester, cash);

      await confirm(tester, 500);

      expect(find.text(fr.cashRefusedTitle), findsOneWidget);
      expect(find.text(fr.cashFailureHandoverValidated), findsOneWidget);
      expect(find.textContaining('gestionnaire de flotte'), findsOneWidget);
      expect(find.text(fr.rideTrace('T-1')), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsNothing);
      expect(button(fr.rideRefresh), findsOneWidget);
    });

    testWidgets('404, 403 et autres refus : message clair et « Actualiser »', (tester) async {
      final Map<CashFailure, String> texts = <CashFailure, String>{
        CashFailure.notFound: fr.cashFailureNotFound,
        CashFailure.forbidden: fr.rideFailureForbidden,
        CashFailure.sessionRequired: fr.rideFailureSessionRequired,
        CashFailure.amountChanged: fr.cashFailureAmountChanged,
        CashFailure.refused: fr.rideFailureRefused,
      };
      for (final MapEntry<CashFailure, String> entry in texts.entries) {
        final FakeCashGateway cash = FakeCashGateway()
          ..answer = (String _, int _) => CashRefused(entry.key);
        await pumpCash(tester, cash);

        await confirm(tester, 500);

        // Course introuvable ou non attribuée : « Encaissement impossible ».
        expect(
          find.text(entry.key == CashFailure.notFound ? fr.cashNotCollectableTitle : fr.cashRefusedTitle),
          findsOneWidget,
          reason: '${entry.key}',
        );
        expect(find.text(entry.value), findsOneWidget, reason: '${entry.key}');
        expect(button(fr.rideRefresh), findsOneWidget, reason: '${entry.key}');
        expect(find.text(fr.cashPaidTitle), findsNothing, reason: '${entry.key}');
      }
    });

    testWidgets('« Actualiser » après un refus : relit la course, le geste revient', (tester) async {
      final FakeCashGateway cash = FakeCashGateway()
        ..answer = (String _, int _) => const CashRefused(CashFailure.amountChanged);
      final FakeRideGateway rides = FakeRideGateway(ride: completedRide());
      await pumpCash(tester, cash, rides: rides);
      await confirm(tester, 500);
      rides.ride = completedRide(amount: 400, revision: 6);

      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();

      // Une lecture à l'ouverture, une à la relecture.
      expect(rides.loaded, <String>[demoRideId, demoRideId]);
      expect(find.text(xof(400)), findsOneWidget);
      expect(button(fr.cashConfirm(xof(400))), findsOneWidget);
    });

    testWidgets('réponse illisible : état incertain, « Actualiser » tranche', (tester) async {
      final FakeCashGateway cash = FakeCashGateway()..answer = (String _, int _) => const CashUnknown();
      final FakeRideGateway rides = FakeRideGateway(ride: completedRide());
      await pumpCash(tester, cash, rides: rides);

      await confirm(tester, 500);

      expect(find.text(fr.cashUncertainTitle), findsOneWidget);
      expect(find.text(fr.cashUncertainText), findsOneWidget);
      expect(find.textContaining('Confirmer'), findsNothing);

      rides.ride = completedRide(status: RideStatus.paid, revision: 6);
      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();

      expect(find.text(fr.cashPaidTitle), findsOneWidget);
    });
  });

  group('« Je suis disponible » quand l’encaissement ne peut plus aboutir ou attend le réseau', () {
    /// « Je suis disponible » : principal (72 dp au moins, actif, au-dessus), « Actualiser » :
    /// secondaire (64 dp, dessous) ; un appui rend la main une fois, sans nouvel envoi.
    Future<void> expectAvailableFirst(
      WidgetTester tester,
      FakeCashGateway cash,
      int Function() available, {
      required bool refreshEnabled,
    }) async {
      final RideButton primary = tester.widget<RideButton>(button(fr.cashAvailable));
      expect(primary.onPressed, isNotNull);
      expect(primary.secondary, isFalse);
      expectVisibleWithoutScrolling(tester, button(fr.cashAvailable));
      expect(tester.getSize(button(fr.cashAvailable)).height, greaterThanOrEqualTo(72));

      final RideButton refresh = tester.widget<RideButton>(button(fr.rideRefresh));
      expect(refresh.secondary, isTrue);
      expect(refresh.onPressed == null, !refreshEnabled);
      expect(tester.getSize(button(fr.rideRefresh)).height, greaterThanOrEqualTo(64));
      expect(
        tester.getTopLeft(button(fr.rideRefresh)).dy,
        greaterThan(tester.getBottomLeft(button(fr.cashAvailable)).dy),
      );

      final int sent = cash.recorded.length;
      await tester.tap(button(fr.cashAvailable));
      await tester.pump();
      expect(available(), 1);
      expect(cash.recorded, hasLength(sent));
    }

    testWidgets('remise de caisse déjà validée', (tester) async {
      int available = 0;
      final FakeCashGateway cash = FakeCashGateway()
        ..answer = (String _, int _) => const CashRefused(CashFailure.handoverValidated);
      await pumpCash(tester, cash, onAvailable: () => available++);
      await confirm(tester, 500);

      await expectAvailableFirst(tester, cash, () => available, refreshEnabled: true);
    });

    testWidgets('course introuvable ou non attribuée', (tester) async {
      int available = 0;
      final FakeCashGateway cash = FakeCashGateway()
        ..answer = (String _, int _) => const CashRefused(CashFailure.notFound);
      await pumpCash(tester, cash, onAvailable: () => available++);
      await confirm(tester, 500);

      expect(find.text(fr.cashNotCollectableTitle), findsOneWidget);
      await expectAvailableFirst(tester, cash, () => available, refreshEnabled: true);
    });

    testWidgets('encaissement en file, réseau présent : « Actualiser » actif', (tester) async {
      int available = 0;
      final FakeCashGateway cash = queuedGateway();
      await pumpCash(tester, cash, onAvailable: () => available++);
      await confirm(tester, 500);

      expect(find.text(fr.cashQueuedNotPaid), findsOneWidget);
      await expectAvailableFirst(tester, cash, () => available, refreshEnabled: true);
    });

    testWidgets('encaissement en file, hors réseau : « Actualiser » inactif', (tester) async {
      int available = 0;
      final FakeCashGateway cash = queuedGateway();
      await pumpCash(
        tester,
        cash,
        network: FakeNetworkStatus()..online = false,
        onAvailable: () => available++,
      );
      await confirm(tester, 500);

      await expectAvailableFirst(tester, cash, () => available, refreshEnabled: false);
    });

    testWidgets('les autres refus gardent « Actualiser » en principal, sans « Je suis disponible »', (tester) async {
      for (final CashFailure failure in <CashFailure>[
        CashFailure.forbidden,
        CashFailure.sessionRequired,
        CashFailure.amountChanged,
        CashFailure.refused,
      ]) {
        final FakeCashGateway cash = FakeCashGateway()
          ..answer = (String _, int _) => CashRefused(failure);
        await pumpCash(tester, cash);
        await confirm(tester, 500);

        expect(button(fr.cashAvailable), findsNothing, reason: '$failure');
        expect(tester.widget<RideButton>(button(fr.rideRefresh)).secondary, isFalse, reason: '$failure');
      }
    });
  });

  group('course non encaissable', () {
    testWidgets('montant dû non servi : aucun geste d’encaissement, « Actualiser »', (tester) async {
      final FakeCashGateway cash = FakeCashGateway();
      await pumpCash(tester, cash, ride: completedRide(amount: null));

      expect(find.text(fr.cashNotCollectableTitle), findsOneWidget);
      expect(find.textContaining('Confirmer'), findsNothing);
      expect(button(fr.rideRefresh), findsOneWidget);
      expect(cash.recorded, isEmpty);
    });
  });

  group('accessibilité', () {
    testWidgets('texte à 130 % : geste visible, aucune erreur de mise en page', (tester) async {
      await pumpCash(tester, FakeCashGateway(), textScale: 1.3);

      expectVisibleWithoutScrolling(tester, button(fr.cashConfirm(xof(500))), minHeight: 96);
      expect(tester.takeException(), isNull);
    });

    testWidgets('texte à 130 % : encaissement en file lisible, « Actualiser » visible', (tester) async {
      await pumpCash(tester, queuedGateway(), textScale: 1.3);
      await confirm(tester, 500);

      expectVisibleWithoutScrolling(tester, button(fr.cashAvailable));
      expectVisibleWithoutScrolling(tester, button(fr.rideRefresh), minHeight: 64);
      expect(tester.takeException(), isNull);
    });

    testWidgets('grand montant : le montant rétrécit au lieu de déborder', (tester) async {
      await pumpCash(tester, FakeCashGateway(), ride: completedRide(amount: 120000));

      expect(find.text(xof(120000)), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  });

  group('depuis « Course terminée »', () {
    Future<(FakeCashGateway, FakeRideGateway)> pumpFromRide(
      WidgetTester tester, {
      FakeCashGateway? cash,
      VoidCallback? onAvailable,
    }) async {
      usePhonePortrait(tester);
      final FakeCashGateway fakeCash = cash ?? FakeCashGateway();
      final FakeRideGateway rides = FakeRideGateway(ride: completedRide());
      final ProviderContainer container = cashContainer(fakeCash, rides);
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: container,
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            theme: FidjuTheme.light(tablet: true),
            locale: const Locale('fr'),
            supportedLocales: AppLocalizations.supportedLocales,
            localizationsDelegates: AppLocalizations.localizationsDelegates,
            home: RideScreen(rideId: demoRideId, onAvailable: onAvailable),
          ),
        ),
      );
      await tester.pump();
      await tester.pumpAndSettle();
      return (fakeCash, rides);
    }

    testWidgets('« Encaisser en espèces » ouvre l’encaissement du montant dû', (tester) async {
      await pumpFromRide(tester);
      expect(button(fr.rideCollectCash), findsOneWidget);

      await tester.tap(button(fr.rideCollectCash));
      await tester.pumpAndSettle();

      expect(find.byType(CashPaymentScreen), findsOneWidget);
      expect(find.text(fr.cashTitle), findsOneWidget);
      expect(button(fr.cashConfirm(xof(500))), findsOneWidget);
    });

    testWidgets('parcours : encaisser, « Je suis disponible » ferme l’écran, relit la course et prévient l’appelant', (tester) async {
      int available = 0;
      final (FakeCashGateway cash, FakeRideGateway rides) = await pumpFromRide(
        tester,
        onAvailable: () => available++,
      );
      await tester.tap(button(fr.rideCollectCash));
      await tester.pumpAndSettle();
      await confirm(tester, 500);
      expect(cash.recorded, hasLength(1));
      // Le cœur a fait passer la course à PAYEE.
      rides.ride = completedRide(status: RideStatus.paid, revision: 6);

      await tester.tap(button(fr.cashAvailable));
      await tester.pumpAndSettle();

      expect(available, 1);
      expect(find.byType(CashPaymentScreen), findsNothing);
      expect(find.text(fr.rideStatusPaid), findsOneWidget);
      // « Course payée » avec « Je suis disponible » (paiement enregistré par ce téléphone).
      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      // Course payée : plus de geste d'encaissement.
      expect(button(fr.rideCollectCash), findsNothing);
      expect(button(fr.waveQrTitle), findsNothing);
      expect(find.byType(CashPaymentScreen), findsNothing);
    });

    testWidgets('sans réseau : l’encaissement est en file et la course n’est pas dite payée', (tester) async {
      await pumpFromRide(tester, cash: queuedGateway());
      await tester.tap(button(fr.rideCollectCash));
      await tester.pumpAndSettle();

      await confirm(tester, 500);

      expect(find.text(fr.cashQueuedTitle), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsNothing);
    });
  });
}
