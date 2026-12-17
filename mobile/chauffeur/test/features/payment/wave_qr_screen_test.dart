import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:chauffeur/features/offer/offer_format.dart';
import 'package:chauffeur/features/payment/cash_payment_screen.dart';
import 'package:chauffeur/features/payment/wave_qr_controller.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/payment/wave_qr_screen.dart';
import 'package:chauffeur/features/ride/ride_controller.dart' show rideControllerProvider, waveRefreshIntervalProvider;
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_screen.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart';
import 'cash_fakes.dart';
import 'wave_qr_fakes.dart';

/// Écrans « Paiement par Wave » (maquette 03) et « Course payée » par déclaration
/// (maquettes 05 et 06), issue #562.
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

  FakeWaveQrGateway queuedGateway() =>
      FakeWaveQrGateway()..answer = (String _, int _) => const WaveQrQueued('k1');

  group('« Paiement par Wave »', () {
    testWidgets('montant dû en grand, consigne, trois vérifications, geste de 96 dp sans défiler', (tester) async {
      await pumpWaveQr(tester, FakeWaveQrGateway());

      expect(find.text(fr.rideStatusCompleted), findsOneWidget);
      expect(find.text(fr.waveQrTitle), findsOneWidget);
      expect(find.text(fr.waveQrDueLabel), findsOneWidget);
      // Le montant dû, deux fois : en grand et dans la première vérification.
      expect(find.text(xof(500)), findsOneWidget);
      expect(find.text(fr.waveQrCheckAmount(xof(500))), findsOneWidget);
      expect(find.text(fr.waveQrShowText), findsOneWidget);
      expect(find.text(fr.waveQrCheckTitle), findsOneWidget);
      // Nom du marchand : « [à fournir] » tant que #12 n'est pas fourni, rien d'inventé.
      expect(find.text(fr.waveQrCheckMerchant), findsOneWidget);
      expect(fr.waveQrCheckMerchant, contains('[à fournir]'));
      expect(find.text(fr.waveQrCheckSuccess), findsOneWidget);
      expect(
        find.byWidgetPredicate((Widget w) => w is Semantics && w.properties.label == fr.waveQrStickerLabel),
        findsOneWidget,
      );
      expect(button(fr.waveQrDeclare), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.waveQrDeclare), minHeight: 96);
      expect(find.text(fr.waveQrOfflineHint), findsNothing);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
    });

    testWidgets('deux gestes seulement : déclarer et repli en espèces (64 dp) ; ni saisie, ni paiement en deux parts', (tester) async {
      await pumpWaveQr(tester, FakeWaveQrGateway());

      expect(find.byType(RideButton), findsNWidgets(2));
      expectVisibleWithoutScrolling(tester, button(fr.waveQrCash), minHeight: 64);
      expect(find.byType(TextField), findsNothing);
      expect(find.byType(TextFormField), findsNothing);
      expect(find.textContaining('partie'), findsNothing);
      expect(find.textContaining('part '), findsNothing);
      expect(find.textContaining('référence'), findsNothing);
      // Les zones tactiles font au moins 48 dp.
      for (final Finder f in <Finder>[button(fr.waveQrDeclare), button(fr.waveQrCash)]) {
        expect(tester.getSize(f).height, greaterThanOrEqualTo(48));
      }
    });

    testWidgets('le montant affiché est celui du cœur, avec séparateur de milliers', (tester) async {
      await pumpWaveQr(tester, FakeWaveQrGateway(), ride: completedRide(amount: 1400));

      expect(find.text(xof(1400)), findsOneWidget);
      expect(find.text(fr.waveQrCheckAmount(xof(1400))), findsOneWidget);
    });

    testWidgets('un seul toucher déclare le montant dû entier, sans confirmation ni saisie', (tester) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway();
      await pumpWaveQr(tester, waveQr);

      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();

      expect(waveQr.declared.single, (demoRideId, 500, demoNow));
      expect(find.byType(AlertDialog), findsNothing);
      // « Course payée », mode, montant, « déclaré » : jamais « confirmé ».
      expect(find.text(fr.rideStatusPaid), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(find.text(fr.waveQrPaidMode), findsOneWidget);
      expect(find.text(xof(500)), findsOneWidget);
      expect(find.text(fr.waveQrPaidText), findsOneWidget);
      expect(find.textContaining('confirmé'), findsNothing);
      // Aucune annulation de la déclaration (proposition 43).
      expect(find.textContaining('Annuler'), findsNothing);
      expect(button(fr.cashAvailable), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.cashAvailable));
    });

    testWidgets('« Je suis disponible » rend la main à l’appelant', (tester) async {
      int available = 0;
      await pumpWaveQr(tester, FakeWaveQrGateway(), onAvailable: () => available++);
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();

      await tester.tap(button(fr.cashAvailable));
      await tester.pump();

      expect(available, 1);
    });

    testWidgets('« Le passager paie en espèces » rend la main à l’appelant sans rien déclarer', (tester) async {
      int cash = 0;
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway();
      await pumpWaveQr(tester, waveQr, onCash: () => cash++);

      await tester.tap(button(fr.waveQrCash));
      await tester.pump();

      expect(cash, 1);
      expect(waveQr.declared, isEmpty);
    });

    testWidgets('envoi en cours : le geste est inactif et un second toucher n’envoie rien', (tester) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()..gate = Completer<void>();
      await pumpWaveQr(tester, waveQr);

      await tester.tap(button(fr.waveQrDeclare));
      await tester.pump(const Duration(milliseconds: 100));

      expect(button(fr.waveQrDeclareSending), findsOneWidget);
      expect(
        tester.widget<TextButton>(find.descendant(of: button(fr.waveQrDeclareSending), matching: find.byType(TextButton))).onPressed,
        isNull,
      );
      expect(waveQr.declared, hasLength(1));

      waveQr.gate!.complete();
      await tester.pumpAndSettle();
      expect(find.text(fr.cashPaidTitle), findsOneWidget);
    });

    testWidgets('sans réseau à l’ouverture : bandeau et indication, la déclaration reste possible', (tester) async {
      await pumpWaveQr(tester, FakeWaveQrGateway(), network: FakeNetworkStatus()..online = false);

      expect(find.text(fr.rideOfflineBanner), findsOneWidget);
      expect(find.text(fr.waveQrOfflineHint), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.waveQrDeclare), minHeight: 96);
    });

    testWidgets('texte à 200 % : aucune erreur de mise en page, les deux gestes atteignables', (tester) async {
      await pumpWaveQr(tester, FakeWaveQrGateway(), textScale: 2.0);

      expect(tester.takeException(), isNull);
      expect(button(fr.waveQrDeclare), findsOneWidget);
      expect(button(fr.waveQrCash), findsOneWidget);
      await tester.ensureVisible(button(fr.waveQrDeclare));
      await tester.pump();
      expect(tester.getRect(button(fr.waveQrDeclare)).height, greaterThanOrEqualTo(96));
    });

    testWidgets('texte à 200 % : le geste déclare aussi', (tester) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway();
      await pumpWaveQr(tester, waveQr, textScale: 2.0);

      await tester.ensureVisible(button(fr.waveQrDeclare));
      await tester.pump();
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();

      expect(waveQr.declared, hasLength(1));
      expect(tester.takeException(), isNull);
    });

    testWidgets('grand montant : le montant rétrécit au lieu de déborder', (tester) async {
      await pumpWaveQr(tester, FakeWaveQrGateway(), ride: completedRide(amount: 120000));

      expect(find.text(xof(120000)), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  });

  group('sans réseau : « Payée · en file »', () {
    testWidgets('déclaration gardée sur le téléphone : pastille, texte de la maquette 06, aucun doublon', (tester) async {
      final FakeWaveQrGateway waveQr = queuedGateway();
      await pumpWaveQr(tester, waveQr, network: FakeNetworkStatus()..online = false);

      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();

      expect(find.text(fr.waveQrQueuedPill), findsOneWidget);
      // Choix C : la carte ne dit pas « Course payée » tant que FIDJU n'a rien reçu.
      expect(find.text(fr.waveQrQueuedTitle), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsNothing);
      expect(find.text(fr.waveQrPaidMode), findsOneWidget);
      expect(find.text(xof(500)), findsOneWidget);
      expect(find.text(fr.waveQrQueuedText), findsOneWidget);
      // Texte exact du prototype (d.paye.fileTexteWave), formule unique (proposition 63, option A).
      expect(
        fr.waveQrQueuedText,
        'Déclaration enregistrée sur le téléphone. Elle partira seule dès que possible. Gardez le téléphone allumé.',
      );
      expect(find.text(fr.rideOfflineBanner), findsOneWidget);
      expect(find.textContaining('confirmé'), findsNothing);
      // Plus de geste de déclaration : un seul envoi, sous une seule clé.
      expect(button(fr.waveQrDeclare), findsNothing);
      expect(button(fr.cashAvailable), findsOneWidget);
      expect(waveQr.declared, hasLength(1));
    });

    testWidgets('résultat tardif : la pastille devient « Payée »', (tester) async {
      final FakeWaveQrGateway waveQr = queuedGateway();
      await pumpWaveQr(tester, waveQr, network: FakeNetworkStatus()..online = false);
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();

      waveQr.emit('k1', WaveQrDone(demoWavePayment()));
      await tester.pumpAndSettle();

      expect(find.text(fr.waveQrQueuedPill), findsNothing);
      expect(find.text(fr.waveQrQueuedTitle), findsNothing);
      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(find.text(fr.rideStatusPaid), findsOneWidget);
      expect(find.text(fr.waveQrPaidText), findsOneWidget);
    });

    testWidgets('texte à 200 % : « Je suis disponible » reste atteignable', (tester) async {
      await pumpWaveQr(
        tester,
        queuedGateway(),
        network: FakeNetworkStatus()..online = false,
        textScale: 2.0,
      );
      await tester.ensureVisible(button(fr.waveQrDeclare));
      await tester.pump();
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();

      expect(find.text(fr.waveQrQueuedPill), findsOneWidget);
      await tester.ensureVisible(button(fr.cashAvailable));
      await tester.pump();
      expect(button(fr.cashAvailable), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  });

  group('un seul paiement en file par course', () {
    testWidgets('texte à 200 %, sans réseau : état dédié sans débordement, « Je suis disponible » atteignable', (tester) async {
      await pumpWaveQr(
        tester,
        FakeWaveQrGateway(),
        cash: FakeCashGateway()..pending = 'c1',
        network: FakeNetworkStatus()..online = false,
        textScale: 2.0,
      );

      expect(tester.takeException(), isNull);
      expect(find.text(fr.waveQrOtherQueuedTitle), findsOneWidget);
      await tester.ensureVisible(button(fr.cashAvailable));
      await tester.pump();
      expect(button(fr.cashAvailable), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('encaissement espèces déjà en file : état dédié, sans geste Wave', (tester) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway();
      await pumpWaveQr(tester, waveQr, cash: FakeCashGateway()..pending = 'c1');

      expect(find.text(fr.waveQrOtherQueuedTitle), findsOneWidget);
      expect(find.text(fr.waveQrOtherQueuedText), findsOneWidget);
      expect(button(fr.waveQrDeclare), findsNothing);
      expect(button(fr.waveQrCash), findsNothing);
      expect(button(fr.cashAvailable), findsOneWidget);
      expect(button(fr.rideRefresh), findsOneWidget);
      expect(waveQr.declared, isEmpty);
    });
  });

  group('refus du cœur, la course n’est pas perdue', () {
    testWidgets('montant dû modifié (422) puis « Actualiser » : nouveau montant et ligne de vérification', (tester) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
        ..answer = (String _, int _) => const WaveQrRefused(WaveQrFailure.amountMismatch);
      final FakeRideGateway rides = FakeRideGateway(ride: completedRide(amount: 500));
      await pumpWaveQr(tester, waveQr, rides: rides);
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();
      expect(find.text(fr.waveQrAmountChanged(xof(700))), findsNothing);
      rides.ride = completedRide(amount: 700, revision: 9);

      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();

      expect(button(fr.waveQrDeclare), findsOneWidget);
      expect(find.text(xof(700)), findsWidgets);
      expect(find.text(fr.waveQrAmountChanged(xof(700))), findsOneWidget);
      expect(find.text(xof(500)), findsNothing);
      expect(find.textContaining(xof(500)), findsNothing);
    });

    testWidgets('montant dû modifié à 100 % : l’avertissement est entièrement visible, au-dessus du premier bouton', (tester) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
        ..answer = (String _, int _) => const WaveQrRefused(WaveQrFailure.amountMismatch);
      final FakeRideGateway rides = FakeRideGateway(ride: completedRide(amount: 500));
      await pumpWaveQr(tester, waveQr, rides: rides);
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();
      rides.ride = completedRide(amount: 700, revision: 9);
      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();

      final Finder warning = find.text(fr.waveQrAmountChanged(xof(700)));
      expect(warning, findsOneWidget);
      final Rect rect = tester.getRect(warning);
      expect(rect.top, greaterThanOrEqualTo(0));
      expect(rect.left, greaterThanOrEqualTo(0));
      expect(rect.right, lessThanOrEqualTo(360));
      expect(rect.bottom, lessThanOrEqualTo(tester.getRect(button(fr.waveQrDeclare)).top));
      // Visible sans défilement : posé avant la carte, juste sous la pastille.
      expect(rect.bottom, lessThanOrEqualTo(tester.getRect(find.text(fr.waveQrTitle)).top));
    });

    testWidgets('refus d’un code inconnu : texte propre à la déclaration, sans « réessayez »', (tester) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
        ..answer = (String _, int _) => const WaveQrRefused(WaveQrFailure.refused);
      await pumpWaveQr(tester, waveQr);
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();

      expect(find.text(fr.waveQrFailureRefused), findsOneWidget);
      expect(fr.waveQrFailureRefused, contains('gestionnaire de flotte'));
      expect(fr.waveQrFailureRefused, isNot(contains('réessayez')));
    });

    testWidgets('déclaration non prise en compte : geste Wave et espèces proposés', (tester) async {
      final FakeWaveQrGateway waveQr = queuedGateway();
      final ProviderContainer container = await pumpWaveQr(tester, waveQr);
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();
      waveQr.pending = null;
      await container.read(waveQrControllerProvider.notifier).refresh();
      await tester.pumpAndSettle();

      expect(find.text(fr.waveQrExpiredTitle), findsOneWidget);
      expect(find.text(fr.waveQrExpiredText), findsOneWidget);
      expect(button(fr.waveQrDeclare), findsOneWidget);
      expect(button(fr.waveQrCash), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.waveQrCash), minHeight: 64);
    });

    Future<void> declareRefused(
      WidgetTester tester,
      WaveQrFailure failure, {
      String? traceId,
    }) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
        ..answer = (String _, int _) => WaveQrRefused(failure, traceId: traceId);
      await pumpWaveQr(tester, waveQr);
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();
    }

    final Map<WaveQrFailure, String Function()> messages = <WaveQrFailure, String Function()>{
      WaveQrFailure.notAllowedInStatus: () => fr.waveQrFailureNotAllowed,
      WaveQrFailure.amountMismatch: () => fr.waveQrFailureAmountMismatch,
      WaveQrFailure.forbidden: () => fr.rideFailureForbidden,
      WaveQrFailure.sessionRequired: () => fr.rideFailureSessionRequired,
      WaveQrFailure.refused: () => fr.waveQrFailureRefused,
    };
    for (final MapEntry<WaveQrFailure, String Function()> entry in messages.entries) {
      testWidgets('${entry.key.name} : titre « Déclaration refusée », message, référence, « Actualiser »', (tester) async {
        await declareRefused(tester, entry.key, traceId: 'T-9');

        expect(find.text(fr.waveQrRefusedTitle), findsOneWidget);
        expect(find.text(entry.value()), findsOneWidget);
        expect(find.text(fr.rideTrace('T-9')), findsOneWidget);
        expect(find.text(fr.cashPaidTitle), findsNothing);
        expect(button(fr.rideRefresh), findsOneWidget);
        expect(button(fr.waveQrDeclare), findsNothing);
      });
    }

    testWidgets('404 : « Déclaration impossible », retour à Disponible possible', (tester) async {
      await declareRefused(tester, WaveQrFailure.notFound);

      expect(find.text(fr.waveQrNotDeclarableTitle), findsOneWidget);
      expect(find.text(fr.cashFailureNotFound), findsOneWidget);
      expect(button(fr.cashAvailable), findsOneWidget);
      expect(button(fr.rideRefresh), findsOneWidget);
    });

    testWidgets('409 déjà payée : « Course payée », ni mode ni montant affirmés', (tester) async {
      await declareRefused(tester, WaveQrFailure.alreadyCompleted);

      expect(find.text(fr.rideStatusPaid), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(find.text(fr.waveQrPaidAlready), findsOneWidget);
      expect(find.text(fr.waveQrPaidMode), findsNothing);
    });

    testWidgets('état incertain : rien d’affirmé, « Actualiser » seul', (tester) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()..declareError = StateError('boum');
      await pumpWaveQr(tester, waveQr);
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();

      expect(find.text(fr.waveQrUncertainTitle), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsNothing);
      expect(button(fr.rideRefresh), findsOneWidget);
      expect(button(fr.waveQrDeclare), findsNothing);
    });
  });

  group('depuis « Course terminée » et « Paiement Wave en attente »', () {
    Future<(FakeWaveQrGateway, FakeCashGateway)> pumpFromRide(
      WidgetTester tester,
      DriverRide ride, {
      VoidCallback? onAvailable,
      bool waiting = false,
    }) async {
      usePhonePortrait(tester);
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway();
      final FakeCashGateway cash = FakeCashGateway();
      final ProviderContainer container = waveQrContainer(
        waveQr,
        FakeRideGateway(ride: ride),
        cash: cash,
        extraOverrides: <Override>[
          if (waiting) waveRefreshIntervalProvider.overrideWithValue(const Duration(seconds: 5)),
        ],
      );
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
      if (waiting) {
        // L'anneau de l'attente tourne sans fin : pas de `pumpAndSettle`.
        await tester.pump(const Duration(milliseconds: 100));
      } else {
        await tester.pumpAndSettle();
      }
      return (waveQr, cash);
    }

    testWidgets('choix du mode : espèces en jaune (96 dp), « Paiement par Wave » en blanc (72 dp), pas de deux parts', (tester) async {
      await pumpFromRide(tester, completedRide());

      expect(button(fr.rideCollectCash), findsOneWidget);
      expect(button(fr.waveQrTitle), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.rideCollectCash), minHeight: 96);
      expectVisibleWithoutScrolling(tester, button(fr.waveQrTitle), minHeight: 72);
      expect(find.byType(RideButton), findsNWidgets(2));
      expect(find.textContaining('partie'), findsNothing);
    });

    testWidgets('« Paiement par Wave » ouvre l’écran du QR, de toute origine de course', (tester) async {
      await pumpFromRide(tester, completedRide());

      await tester.tap(button(fr.waveQrTitle));
      await tester.pumpAndSettle();

      expect(find.byType(WaveQrScreen), findsOneWidget);
      expect(button(fr.waveQrDeclare), findsOneWidget);
    });

    testWidgets('parcours : déclarer, « Je suis disponible » ferme l’écran, relit la course et prévient l’appelant', (tester) async {
      int available = 0;
      final (FakeWaveQrGateway waveQr, _) = await pumpFromRide(
        tester,
        completedRide(),
        onAvailable: () => available++,
      );
      await tester.tap(button(fr.waveQrTitle));
      await tester.pumpAndSettle();
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();
      expect(waveQr.declared, hasLength(1));

      await tester.tap(button(fr.cashAvailable));
      await tester.pumpAndSettle();

      expect(available, 1);
      expect(find.byType(WaveQrScreen), findsNothing);
    });

    testWidgets('« Le passager paie en espèces » remplace l’écran du QR par l’encaissement du montant dû', (tester) async {
      await pumpFromRide(tester, completedRide());
      await tester.tap(button(fr.waveQrTitle));
      await tester.pumpAndSettle();

      await tester.tap(button(fr.waveQrCash));
      await tester.pumpAndSettle();

      expect(find.byType(WaveQrScreen), findsNothing);
      expect(find.byType(CashPaymentScreen), findsOneWidget);
      expect(button(fr.cashConfirm(xof(500))), findsOneWidget);
    });

    testWidgets('pendant l’attente du paiement Wave en ligne : la déclaration est offerte aussi', (tester) async {
      await pumpFromRide(
        tester,
        waveCompleted(deadline: demoDeadline),
        waiting: true,
      );
      expect(find.text(fr.waveWaitingTitle), findsOneWidget);
      expect(button(fr.waveQrTitle), findsOneWidget);
      // Le repli en espèces reste le geste de 96 dp ; la déclaration est secondaire, 64 dp.
      expect(tester.getSize(button(fr.rideCollectCash)).height, greaterThanOrEqualTo(96));
      expect(tester.getSize(button(fr.waveQrTitle)).height, greaterThanOrEqualTo(64));

      await tester.tap(button(fr.waveQrTitle));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 600));
      await tester.pump(const Duration(milliseconds: 100));

      expect(find.byType(WaveQrScreen), findsOneWidget);
      expect(find.text(xof(500)), findsWidgets);
      expect(button(fr.waveQrDeclare), findsOneWidget);
    });

    testWidgets('paiement Wave refusé : la déclaration est offerte, sous « Encaisser … en espèces »', (tester) async {
      await pumpFromRide(
        tester,
        waveCompleted(paymentStatus: RidePaymentStatus.failed, deadline: demoDeadline, revision: 6),
        waiting: true,
      );

      expect(find.text(fr.waveRefusedTitle), findsOneWidget);
      expect(button(fr.waveQrTitle), findsOneWidget);
    });
  });

  group('course payée pendant l’affichage (paiement Wave en ligne abouti)', () {
    testWidgets('prête : « Course payée », plus aucun bouton de paiement', (tester) async {
      final FakeRideGateway rides = FakeRideGateway(ride: completedRide());
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway();
      final ProviderContainer container = await pumpWaveQr(tester, waveQr, rides: rides);
      expect(button(fr.waveQrDeclare), findsOneWidget);

      // L'écran de la course relit la course et la voit PAYEE.
      rides.ride = completedRide(status: RideStatus.paid, revision: 6);
      await container.read(rideControllerProvider.notifier).open(demoRideId);
      await tester.pumpAndSettle();

      expect(button(fr.waveQrDeclare), findsNothing);
      expect(button(fr.waveQrCash), findsNothing);
      expect(find.text(fr.rideStatusPaid), findsOneWidget);
      expect(find.text(fr.waveQrPaidAlready), findsOneWidget);
      expect(button(fr.cashAvailable), findsOneWidget);
      expect(waveQr.declared, isEmpty);
    });
  });

  group('texte à 200 %, sans réseau : les autres états', () {
    testWidgets('course payée pendant l’affichage : « Je suis disponible » atteignable', (tester) async {
      final FakeRideGateway rides = FakeRideGateway(ride: completedRide());
      final ProviderContainer container = await pumpWaveQr(
        tester,
        FakeWaveQrGateway(),
        rides: rides,
        network: FakeNetworkStatus()..online = false,
        textScale: 2.0,
      );
      rides.ride = completedRide(status: RideStatus.paid, revision: 6);
      await container.read(rideControllerProvider.notifier).open(demoRideId);
      await tester.pumpAndSettle();

      expect(tester.takeException(), isNull);
      expect(find.text(fr.rideStatusPaid), findsOneWidget);
      await tester.ensureVisible(button(fr.cashAvailable));
      await tester.pump();
      expect(button(fr.cashAvailable), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('montant dû modifié : la ligne de vérification et le geste restent atteignables', (tester) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
        ..answer = (String _, int _) => const WaveQrRefused(WaveQrFailure.amountMismatch);
      final FakeRideGateway rides = FakeRideGateway(ride: completedRide(amount: 500));
      await pumpWaveQr(
        tester,
        waveQr,
        rides: rides,
        network: FakeNetworkStatus()..online = false,
        textScale: 2.0,
      );
      await tester.ensureVisible(button(fr.waveQrDeclare));
      await tester.pump();
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();
      rides.ride = completedRide(amount: 700, revision: 9);
      await tester.ensureVisible(button(fr.rideRefresh));
      await tester.pump();
      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();

      expect(tester.takeException(), isNull);
      expect(find.text(fr.waveQrAmountChanged(xof(700))), findsOneWidget);
      await tester.ensureVisible(button(fr.waveQrDeclare));
      await tester.pump();
      expect(button(fr.waveQrDeclare), findsOneWidget);
    });
  });

  group('textes', () {
    test('« téléphone », jamais « tablette » (ADR 0058) ; « déclaré », jamais « confirmé » (proposition 43)', () {
      final Map<String, Object?> arb =
          jsonDecode(File('lib/l10n/app_fr.arb').readAsStringSync()) as Map<String, Object?>;
      final Iterable<MapEntry<String, Object?>> texts = arb.entries.where(
        (MapEntry<String, Object?> e) => e.key.startsWith('waveQr') && e.value is String,
      );
      expect(texts, isNotEmpty);
      for (final MapEntry<String, Object?> entry in texts) {
        final String value = (entry.value! as String).toLowerCase();
        expect(value, isNot(contains('tablette')), reason: entry.key);
        expect(value, isNot(contains('confirmé')), reason: entry.key);
      }
      expect(fr.waveQrPaidText.toLowerCase(), contains('déclaré'));
      expect(AppLocalizations.supportedLocales, const <Locale>[Locale('fr')]);
    });
  });
}
