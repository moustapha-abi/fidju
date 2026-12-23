import 'dart:convert';
import 'dart:io';

import 'package:chauffeur/features/payment/wave_qr_availability.dart';
import 'package:chauffeur/features/payment/wave_qr_controller.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart' show frTexts;
import '../service/service_fakes.dart' show FakeCloseGateway, FakeShiftGateway;
import 'wave_qr_fakes.dart';

/// Réglage du cœur inactif (ADR 0089, L1-RID-03) : l'écran « Paiement par Wave » n'offre plus
/// la déclaration ; le refus `422 PAYMENT_PROVIDER_NOT_AVAILABLE` a son message, distinct du
/// refus générique, et « Encaisser en espèces » reste le seul geste.
void main() {
  final AppLocalizations fr = frTexts();

  Finder button(String label) => find.widgetWithText(RideButton, label);

  /// Réglage lu avec le service, modifiable en cours de test.
  final NotifierProvider<_Flag, bool> flagProvider = NotifierProvider<_Flag, bool>(_Flag.new);

  List<Override> flagged() => <Override>[
    waveQrOfferedProvider.overrideWith((Ref ref) => ref.watch(flagProvider)),
    // Le service du chauffeur n'est pas l'objet de ces tests : lecture sans service.
    shiftGatewayProvider.overrideWithValue(FakeShiftGateway()),
    closeGatewayProvider.overrideWithValue(FakeCloseGateway()),
  ];

  FakeWaveQrGateway refusing({String? traceId}) => FakeWaveQrGateway()
    ..answer = (String _, int _) => WaveQrRefused(WaveQrFailure.providerNotAvailable, traceId: traceId);

  /// Le message du refus : propre à ce cas, jamais le refus générique.
  void expectUnavailableMessage() {
    expect(find.text(fr.waveQrUnavailableTitle), findsOneWidget);
    expect(find.text(fr.waveQrFailureUnavailable), findsOneWidget);
    expect(find.text(fr.waveQrRefusedTitle), findsNothing);
    expect(find.text(fr.waveQrFailureRefused), findsNothing);
    expect(button(fr.waveQrDeclare), findsNothing);
    expect(button(fr.waveQrCash), findsNothing);
  }

  group('refus 422 PAYMENT_PROVIDER_NOT_AVAILABLE', () {
    testWidgets('refus direct : message propre, « Encaisser en espèces » seul geste', (tester) async {
      int cash = 0;
      await pumpWaveQr(
        tester,
        refusing(traceId: 'trace-422'),
        onCash: () => cash++,
        waveQrOffered: null,
        extra: flagged(),
      );
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();

      expectUnavailableMessage();
      expect(find.text(fr.rideTrace('trace-422')), findsOneWidget);
      expect(find.byType(RideButton), findsOneWidget);
      expect(tester.getSize(button(fr.rideCollectCash)).height, greaterThanOrEqualTo(96));

      await tester.tap(button(fr.rideCollectCash));
      expect(cash, 1);
    });

    testWidgets('refus reçu après une mise en file : même message, même geste', (tester) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
        ..answer = (String _, int _) => const WaveQrQueued('k1');
      await pumpWaveQr(tester, waveQr, waveQrOffered: null, extra: flagged());
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();
      expect(find.text(fr.waveQrQueuedPill), findsOneWidget);

      waveQr.emit('k1', const WaveQrRefused(WaveQrFailure.providerNotAvailable));
      await tester.pumpAndSettle();

      expectUnavailableMessage();
      expect(button(fr.rideCollectCash), findsOneWidget);
    });

    test('le message dit : Wave indisponible, rien d’enregistré, course non payée, gestionnaire, espèces', () {
      final String text = fr.waveQrFailureUnavailable;

      expect(
        text,
        'Wave n’est pas disponible pour le moment. Rien n’est enregistré\u00a0: la course n’est pas payée. '
        'Le passager a déjà payé par Wave\u00a0? Prévenez le gestionnaire de flotte. Sinon, encaissez en espèces.',
      );
      // Le cas « déjà payé » passe avant les espèces.
      expect(text.indexOf('déjà payé'), lessThan(text.indexOf('encaissez en espèces')));
      // Aucune invitation à faire payer de nouveau (ni à déclarer de nouveau).
      for (final String forbidden in <String>['de nouveau', 'à nouveau', 'recommenc', 'réessay', 'Déclarez']) {
        expect(text, isNot(contains(forbidden)), reason: forbidden);
      }
    });

    testWidgets('le refus générique garde son texte et ses gestes', (tester) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
        ..answer = (String _, int _) => const WaveQrRefused(WaveQrFailure.refused);
      await pumpWaveQr(tester, waveQr, waveQrOffered: null, extra: flagged());
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();

      expect(find.text(fr.waveQrRefusedTitle), findsOneWidget);
      expect(find.text(fr.waveQrFailureRefused), findsOneWidget);
      expect(find.text(fr.waveQrUnavailableTitle), findsNothing);
    });

    testWidgets('texte à 200 % : pas de débordement, « Encaisser en espèces » atteignable', (tester) async {
      await pumpWaveQr(tester, refusing(), textScale: 2.0, waveQrOffered: null, extra: flagged());
      await tester.ensureVisible(button(fr.waveQrDeclare));
      await tester.pump();
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();

      expect(tester.takeException(), isNull);
      await tester.ensureVisible(button(fr.rideCollectCash));
      await tester.pump();
      expect(button(fr.rideCollectCash), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  });

  group('« Déclaration non prise en compte »', () {
    Future<(ProviderContainer, FakeWaveQrGateway)> pumpExpired(
      WidgetTester tester, {
      required bool stillOffered,
      VoidCallback? onCash,
    }) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
        ..answer = (String _, int _) => const WaveQrQueued('k1');
      final ProviderContainer container = await pumpWaveQr(
        tester,
        waveQr,
        onCash: onCash,
        waveQrOffered: null,
        extra: flagged(),
      );
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();
      if (!stillOffered) container.read(flagProvider.notifier).set(false);
      // La déclaration quitte la file sans résultat : elle n'a pas été reçue.
      waveQr.pending = null;
      await container.read(waveQrControllerProvider.notifier).refresh();
      await tester.pumpAndSettle();
      return (container, waveQr);
    }

    testWidgets('réglage actif : « Déclarez-la de nouveau » et le geste Wave restent', (tester) async {
      await pumpExpired(tester, stillOffered: true);

      expect(find.text(fr.waveQrExpiredTitle), findsOneWidget);
      expect(find.text(fr.waveQrExpiredText), findsOneWidget);
      expect(button(fr.waveQrDeclare), findsOneWidget);
      expect(button(fr.waveQrCash), findsOneWidget);
    });

    testWidgets('réglage inactif : plus de déclaration, texte sans invitation, espèces seules', (tester) async {
      int cash = 0;
      await pumpExpired(tester, stillOffered: false, onCash: () => cash++);

      expect(find.text(fr.waveQrExpiredTitle), findsOneWidget);
      expect(find.text(fr.waveQrExpiredClosedText), findsOneWidget);
      expect(find.text(fr.waveQrExpiredText), findsNothing);
      expect(button(fr.waveQrDeclare), findsNothing);
      expect(button(fr.waveQrCash), findsNothing);
      expect(find.byType(RideButton), findsOneWidget);
      expect(tester.getSize(button(fr.rideCollectCash)).height, greaterThanOrEqualTo(96));
      final String text = fr.waveQrExpiredClosedText;
      expect(
        text,
        'Ce que vous aviez déclaré sur le téléphone n’a pas été enregistré. La course n’est pas payée. '
        'Le passager a déjà payé par Wave\u00a0? Prévenez le gestionnaire de flotte. Sinon, encaissez en espèces.',
      );
      expect(text.indexOf('déjà payé'), lessThan(text.indexOf('encaissez en espèces')));
      for (final String forbidden in <String>['de nouveau', 'à nouveau', 'Déclarez']) {
        expect(text, isNot(contains(forbidden)), reason: forbidden);
      }

      await tester.tap(button(fr.rideCollectCash));
      expect(cash, 1);
    });
  });

  group('écran prêt dont le réglage devient inactif', () {
    testWidgets('actif : la déclaration est offerte', (tester) async {
      await pumpWaveQr(tester, FakeWaveQrGateway(), waveQrOffered: null, extra: flagged());

      expect(button(fr.waveQrDeclare), findsOneWidget);
      expect(find.text(fr.waveQrUnavailableTitle), findsNothing);
    });

    testWidgets('inactif à l’ouverture : plus de déclaration, espèces seules', (tester) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway();
      await pumpWaveQr(tester, waveQr, waveQrOffered: false);

      expect(find.text(fr.waveQrUnavailableTitle), findsOneWidget);
      expect(find.text(fr.waveQrFailureUnavailable), findsOneWidget);
      expect(button(fr.waveQrDeclare), findsNothing);
      expect(button(fr.waveQrCash), findsNothing);
      expect(button(fr.rideCollectCash), findsOneWidget);
      expect(waveQr.declared, isEmpty);
    });

    testWidgets('devenu inactif écran ouvert : la déclaration disparaît', (tester) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway();
      final ProviderContainer container = await pumpWaveQr(tester, waveQr, waveQrOffered: null, extra: flagged());
      expect(button(fr.waveQrDeclare), findsOneWidget);

      container.read(flagProvider.notifier).set(false);
      await tester.pumpAndSettle();

      expect(button(fr.waveQrDeclare), findsNothing);
      expect(button(fr.rideCollectCash), findsOneWidget);
      expect(waveQr.declared, isEmpty);
    });
  });

  group('textes', () {
    test('« téléphone », jamais « tablette » ; « déclaré », jamais « confirmé » ; espaces insécables', () {
      final Map<String, Object?> arb =
          jsonDecode(File('lib/l10n/app_fr.arb').readAsStringSync()) as Map<String, Object?>;
      for (final String key in <String>[
        'waveQrUnavailableTitle',
        'waveQrFailureUnavailable',
        'waveQrExpiredClosedText',
      ]) {
        final String value = arb[key]! as String;
        expect(value.toLowerCase(), isNot(contains('tablette')), reason: key);
        expect(value.toLowerCase(), isNot(contains('confirmé')), reason: key);
        // Deux-points précédé d'une espace insécable, jamais d'une espace ordinaire.
        expect(value, isNot(contains(' :')), reason: key);
        expect(value, isNot(contains(' ?')), reason: key);
        expect(arb['@$key'].toString(), isNot(contains('relire par le design')), reason: key);
        expect(arb['@$key'], isNotNull, reason: key);
      }
      expect(arb['waveQrFailureUnavailable']! as String, contains('enregistré\u00a0:'));
      expect(arb['waveQrExpiredClosedText']! as String, contains('Wave\u00a0?'));
    });
  });
}

class _Flag extends Notifier<bool> {
  @override
  bool build() => true;

  void set(bool value) => state = value;
}
