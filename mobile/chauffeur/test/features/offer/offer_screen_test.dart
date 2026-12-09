import 'dart:async';
import 'dart:math' as math;

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'offer_fakes.dart';

void main() {
  final AppLocalizations fr = frTexts();

  Finder button(String label) => find.widgetWithText(TextButton, label);

  TextButton textButton(WidgetTester tester, String label) =>
      tester.widget<TextButton>(button(label));

  Future<void> tapAndSettle(WidgetTester tester, String label) async {
    await tester.tap(button(label));
    await tester.pumpAndSettle();
  }

  /// Fait avancer l'horloge puis la minuterie d'une seconde, [seconds] fois.
  Future<void> advance(WidgetTester tester, OfferEnv env, int seconds) async {
    for (int i = 0; i < seconds; i++) {
      env.now = env.now.add(const Duration(seconds: 1));
      env.controller.tick();
      await tester.pump();
      // Une relecture de l'état du réseau (asynchrone) peut suivre le tick.
      await tester.pump();
    }
  }

  group('proposition ouverte', () {
    testWidgets('montre départ, arrivée, distance, temps, montant et paiement', (tester) async {
      await pumpOffer(tester, OfferEnv());

      expect(find.text(fr.offerTitle), findsOneWidget);
      expect(find.text(fr.offerPickupLabel), findsOneWidget);
      expect(find.text('Boucotte, près de la pharmacie'), findsOneWidget);
      expect(find.text(fr.offerDropoffLabel), findsOneWidget);
      expect(find.text('Marché Saint-Maur'), findsOneWidget);
      expect(find.text(fr.offerFromYou('1,2 km · 4 min')), findsOneWidget);
      expect(find.text(fr.offerAmountLabel), findsOneWidget);
      expect(find.text(fr.offerAmountValue('500')), findsOneWidget);
      expect(find.text(fr.offerPaymentLabel), findsOneWidget);
      expect(find.text(fr.offerPaymentWave), findsOneWidget);
      expect(find.text(fr.offerPaymentAfterRide), findsOneWidget);
      expect(find.text(fr.offerRemainingLabel), findsOneWidget);
      expect(find.text(fr.offerRemainingSeconds(30)), findsOneWidget);
      expect(find.byType(FidjuLogo), findsOneWidget);
    });

    testWidgets('« Accepter » fait 72 dp, « Refuser » 64 dp, les deux sont actifs', (tester) async {
      await pumpOffer(tester, OfferEnv());

      expect(tester.getSize(button(fr.offerAccept)).height, greaterThanOrEqualTo(72));
      expect(tester.getSize(button(fr.offerDecline)).height, greaterThanOrEqualTo(64));
      expect(textButton(tester, fr.offerAccept).onPressed, isNotNull);
      expect(textButton(tester, fr.offerDecline).onPressed, isNotNull);
      // Au moins 8 dp entre les deux boutons (ADR 0058).
      final double gap = tester.getTopLeft(button(fr.offerDecline)).dy -
          tester.getBottomLeft(button(fr.offerAccept)).dy;
      expect(gap, greaterThanOrEqualTo(8));
    });

    testWidgets('paiement en espèces, montant dû avant le prix annoncé, arrivée absente', (tester) async {
      final OfferEnv env = OfferEnv(
        gateway: FakeOfferGateway(
          current: CurrentOffer(
            offer: DispatchOffer.tryParse(
              offerJson(
                paymentMethod: 'CASH',
                amountDueXof: 1400,
                dropoff: null,
                pickupDistanceMeters: 850,
                pickupEtaSeconds: 90,
              ),
            )!,
          ),
        ),
      );
      await pumpOffer(tester, env);

      expect(find.text(fr.offerPaymentCash), findsOneWidget);
      expect(find.text(fr.offerAmountValue('1 400')), findsOneWidget);
      expect(find.text(fr.offerDropoffLabel), findsNothing);
      expect(find.text(fr.offerFromYou('850 m · 2 min')), findsOneWidget);
    });

    testWidgets('sans montant ni paiement servis, les deux cartes disparaissent', (tester) async {
      final OfferEnv env = OfferEnv(
        gateway: FakeOfferGateway(
          current: CurrentOffer(
            offer: DispatchOffer.tryParse(
              offerJson(
                announcedPriceXof: null,
                paymentMethod: null,
                pickupDistanceMeters: null,
                pickupEtaSeconds: null,
              ),
            )!,
          ),
        ),
      );
      await pumpOffer(tester, env);

      expect(find.text(fr.offerAmountLabel), findsNothing);
      expect(find.text(fr.offerPaymentLabel), findsNothing);
      expect(find.textContaining('de vous'), findsNothing);
      expect(button(fr.offerAccept), findsOneWidget);
    });

    testWidgets('lieu sans libellé : texte de repli, jamais un point GPS', (tester) async {
      final Map<String, Object?> json = offerJson();
      json['pickup'] = <String, Object?>{
        'point': <String, Object?>{'lat': 12.56, 'lng': -16.27},
        'label': null,
      };
      final OfferEnv env = OfferEnv(
        gateway: FakeOfferGateway(current: CurrentOffer(offer: DispatchOffer.tryParse(json)!)),
      );
      await pumpOffer(tester, env);

      expect(find.text(fr.offerPlaceUnnamed), findsOneWidget);
      expect(find.textContaining('12.56'), findsNothing);
    });

    testWidgets('le temps restant décroît à l\'écran, la barre se vide', (tester) async {
      final OfferEnv env = OfferEnv();
      await pumpOffer(tester, env);
      final double full = tester.getSize(find.byKey(const ValueKey<String>('offer-countdown-bar'))).width;

      await advance(tester, env, 15);

      expect(find.text(fr.offerRemainingSeconds(15)), findsOneWidget);
      final double half = tester.getSize(find.byKey(const ValueKey<String>('offer-countdown-bar'))).width;
      expect(half, closeTo(full / 2, 0.5));
    });

    testWidgets('le temps restant est annoncé par une phrase complète', (tester) async {
      final SemanticsHandle handle = tester.ensureSemantics();
      await pumpOffer(tester, OfferEnv());

      expect(find.bySemanticsLabel(fr.offerRemainingSemantics(30)), findsOneWidget);
      handle.dispose();
    });

    testWidgets('texte à 130 % : rien ne déborde, les boutons restent à l\'écran', (tester) async {
      await pumpOffer(tester, OfferEnv(), textScale: 1.3);

      expect(tester.takeException(), isNull);
      expect(tester.getRect(button(fr.offerAccept)).bottom, lessThanOrEqualTo(800));
      expect(tester.getRect(button(fr.offerDecline)).bottom, lessThanOrEqualTo(800));
      expect(tester.getSize(button(fr.offerAccept)).height, greaterThanOrEqualTo(72));
    });

    testWidgets('texte à 130 % : un indice visible dit que le corps défile encore', (tester) async {
      await pumpOffer(tester, OfferEnv(), textScale: 1.3);

      expect(find.byKey(const ValueKey<String>('scroll-hint')), findsOneWidget);
    });

    testWidgets('contenu court : tout tient, aucun indice de défilement', (tester) async {
      await pumpOffer(tester, OfferEnv(gateway: FakeOfferGateway()..current = null));

      expect(find.byKey(const ValueKey<String>('scroll-hint')), findsNothing);
    });

    testWidgets('textes de l\'écran : espaces insécables, apostrophes typographiques', (tester) async {
      expect(fr.offerAmountValue('500'), '500 FCFA');
      expect(fr.offerRemainingSeconds(15), '15 s');
      expect(fr.offerOfflineReason, contains('réseau :'));
      expect(fr.offerRemainingSemantics(15), contains('répondre :'));
      for (final String text in <String>[
        fr.offerNoticeDriverNotAvailable,
        fr.offerNoticeRefused,
        fr.offerOutcomeDeclined,
        fr.offerOutcomeExpired,
        fr.offerNoticeServerBusy,
        fr.offerOutcomeUnavailable,
      ]) {
        expect(text, isNot(contains("'")));
        expect(text, isNot(contains(' ')));
      }
      expect(
        fr.offerNoticeDriverNotAvailable,
        'Vous n’êtes plus disponible pour cette course. Vérifiez que votre service est ouvert.',
      );
      expect(
        fr.offerNoticeRefused,
        'Votre réponse n’a pas été prise en compte. Touchez de nouveau le bouton.',
      );
    });

    testWidgets('texte à 200 % : « Accepter » reste accessible', (tester) async {
      await pumpOffer(tester, OfferEnv(), textScale: 2.0);

      expect(tester.takeException(), isNull);
      expect(button(fr.offerAccept), findsOneWidget);
      expect(tester.getRect(button(fr.offerAccept)).bottom, lessThanOrEqualTo(800));
    });
  });

  group('aucun passager à l\'écran (ADR 0019, ADR 0069)', () {
    testWidgets('ni numéro, ni identifiant, ni nom, même si le serveur en envoyait', (tester) async {
      final OfferEnv env = OfferEnv(
        gateway: FakeOfferGateway(
          current: CurrentOffer(
            offer: demoOffer(
              extra: <String, Object?>{
                'passengerId': '0192aaaa-0000-7000-8000-00000000abcd',
                'phoneNumber': '+221771234567',
                'passenger': <String, Object?>{
                  'id': '0192aaaa-0000-7000-8000-00000000abcd',
                  'displayName': 'Awa',
                  'phoneNumber': '+221771234567',
                },
              },
            ),
          ),
        ),
      );
      await pumpOffer(tester, env);

      final List<String> texts = tester
          .widgetList<Text>(find.byType(Text))
          .map((Text t) => t.data ?? t.textSpan?.toPlainText() ?? '')
          .toList();
      expect(texts, isNotEmpty);
      for (final String text in texts) {
        expect(RegExp(r'\+?\d[\d\s. -]{8,}\d').hasMatch(text), isFalse, reason: text);
        expect(text, isNot(contains('221')));
        expect(text, isNot(contains('Awa')));
        expect(text, isNot(contains(demoOfferId)));
        expect(text, isNot(contains(demoRideId)));
        expect(text, isNot(contains('0192aaaa')));
      }
      expect(find.textContaining('Appeler'), findsNothing);
    });
  });

  group('« Accepter »', () {
    testWidgets('acceptée : l\'identifiant de la course est rendu à l\'appelant', (tester) async {
      final OfferEnv env = OfferEnv();
      String? accepted;
      await pumpOffer(tester, env, onAccepted: (String rideId) => accepted = rideId);

      await tapAndSettle(tester, fr.offerAccept);

      expect(accepted, demoRideId);
      expect(find.text(fr.offerAccepted), findsOneWidget);
      expect(env.gateway.accepts, hasLength(1));
    });

    testWidgets('envoi en cours : anneau sur le bouton, les deux boutons inactifs', (tester) async {
      final OfferEnv env = OfferEnv();
      env.gateway.gate = Completer<void>();
      await pumpOffer(tester, env);

      await tester.tap(button(fr.offerAccept));
      await tester.pump();

      expect(find.byType(CircularProgressIndicator), findsOneWidget);
      expect(textButton(tester, fr.offerAccept).onPressed, isNull);
      expect(textButton(tester, fr.offerDecline).onPressed, isNull);

      // Un second appui pendant l'envoi ne renvoie rien.
      await tester.tap(button(fr.offerAccept), warnIfMissed: false);
      await tester.pump();
      expect(env.gateway.accepts, hasLength(1));

      env.gateway.gate!.complete();
      await tester.pumpAndSettle();
      expect(find.text(fr.offerAccepted), findsOneWidget);
    });

    testWidgets('sans réseau : boutons inactifs et raison écrite au-dessus', (tester) async {
      final OfferEnv env = OfferEnv();
      await pumpOffer(tester, env);
      env.network.online = false;

      await advance(tester, env, 1);

      expect(find.text(fr.offerOfflineReason), findsOneWidget);
      expect(textButton(tester, fr.offerAccept).onPressed, isNull);
      expect(textButton(tester, fr.offerDecline).onPressed, isNull);
      // La raison est AU-DESSUS des boutons.
      expect(
        tester.getBottomLeft(find.text(fr.offerOfflineReason)).dy,
        lessThanOrEqualTo(tester.getTopLeft(button(fr.offerAccept)).dy),
      );
    });

    testWidgets('au retour du réseau, les boutons se rallument', (tester) async {
      final OfferEnv env = OfferEnv();
      await pumpOffer(tester, env);
      env.network.online = false;
      await advance(tester, env, 1);
      env.network.online = true;

      await advance(tester, env, 1);

      expect(find.text(fr.offerOfflineReason), findsNothing);
      expect(textButton(tester, fr.offerAccept).onPressed, isNotNull);
      expect(textButton(tester, fr.offerDecline).onPressed, isNotNull);
    });

    testWidgets('acceptation sans réponse : texte neutre, « Vérifier », « Refuser » inactif', (tester) async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRetry(offline: false));
      await pumpOffer(tester, env);

      await tapAndSettle(tester, fr.offerAccept);

      expect(find.text(fr.offerAcceptPending), findsOneWidget);
      expect(find.text(fr.offerOfflineReason), findsNothing);
      expect(find.text(fr.offerNoticeServerBusy), findsNothing);
      expect(find.textContaining('autre tricycle'), findsNothing);
      expect(button(fr.offerAccept), findsNothing);
      expect(textButton(tester, fr.offerVerify).onPressed, isNotNull);
      expect(textButton(tester, fr.offerDecline).onPressed, isNull);

      // « Vérifier » rejoue l'acceptation avec la même clé.
      await tapAndSettle(tester, fr.offerVerify);
      expect(env.gateway.accepts, hasLength(2));
      expect(env.gateway.accepts[1].$2, env.gateway.accepts[0].$2);
      expect(find.text(fr.offerAccepted), findsOneWidget);
    });

    testWidgets('acceptation sans réseau puis échéance locale : toujours en attente, pas de délai écoulé', (tester) async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRetry(offline: true));
      await pumpOffer(tester, env);
      await tapAndSettle(tester, fr.offerAccept);
      env.network.online = false;

      await advance(tester, env, 31);

      expect(find.text(fr.offerAcceptPendingOffline), findsOneWidget);
      expect(find.text(fr.offerOutcomeExpired), findsNothing);
      expect(find.text(fr.offerRemainingSeconds(0)), findsOneWidget);
    });

    testWidgets('en suspens sans réseau : la raison de l\'inactivité est écrite', (tester) async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRetry(offline: true));
      await pumpOffer(tester, env);

      await tapAndSettle(tester, fr.offerAccept);

      expect(find.text(fr.offerAcceptPendingOffline), findsOneWidget);
      expect(fr.offerAcceptPendingOffline, contains('Pas de réseau pour vérifier.'));
      expect(textButton(tester, fr.offerVerify).onPressed, isNull);
      expect(textButton(tester, fr.offerDecline).onPressed, isNull);
    });

    testWidgets('en suspens, 401 au rejeu : message de session en plus, suspens conservé', (tester) async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.addAll(const <OfferAnswerResult>[
        OfferAnswerRetry(offline: false),
        OfferAnswerRefused(OfferFailure.sessionRequired),
      ]);
      await pumpOffer(tester, env);
      await tapAndSettle(tester, fr.offerAccept);

      await tapAndSettle(tester, fr.offerVerify);

      expect(find.text(fr.offerAcceptPending), findsOneWidget);
      expect(find.text(fr.offerNoticeSession), findsOneWidget);
      expect(find.text(fr.offerOutcomeExpired), findsNothing);
      expect(textButton(tester, fr.offerVerify).onPressed, isNotNull);
    });

    testWidgets('en suspens, « en cours de traitement » est couvert par le texte du suspens (voulu)', (tester) async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRetry(offline: false, inProgress: true));
      await pumpOffer(tester, env);

      await tapAndSettle(tester, fr.offerAccept);

      expect(find.text(fr.offerAcceptPending), findsOneWidget);
      expect(find.text(fr.offerNoticeInProgress), findsNothing);
    });

    testWidgets('requête de même clé en cours : « en cours de traitement »', (tester) async {
      final OfferEnv env = OfferEnv();
      env.gateway.declineResults.add(const OfferAnswerRetry(offline: false, inProgress: true));
      await pumpOffer(tester, env);

      await tapAndSettle(tester, fr.offerDecline);

      expect(find.text(fr.offerNoticeInProgress), findsOneWidget);
      expect(find.text(fr.offerNoticeServerBusy), findsNothing);
    });

    testWidgets('refus inconnu : message et référence de support', (tester) async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(
        const OfferAnswerRefused(OfferFailure.refused, traceId: 'trace-42'),
      );
      await pumpOffer(tester, env);

      await tapAndSettle(tester, fr.offerAccept);

      expect(find.text(fr.offerNoticeRefused), findsOneWidget);
      expect(find.text(fr.offerSupportReference('trace-42')), findsOneWidget);
    });

    testWidgets('chauffeur plus disponible : « Accepter » inactif, « Refuser » actif', (tester) async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRefused(OfferFailure.driverNotAvailable));
      await pumpOffer(tester, env);

      await tapAndSettle(tester, fr.offerAccept);

      expect(find.text(fr.offerNoticeDriverNotAvailable), findsOneWidget);
      expect(textButton(tester, fr.offerAccept).onPressed, isNull);
      expect(textButton(tester, fr.offerDecline).onPressed, isNotNull);
    });

    testWidgets('Retry-After : boutons inactifs et raison écrite, puis ils repartent', (tester) async {
      final OfferEnv env = OfferEnv();
      env.gateway.declineResults.add(
        const OfferAnswerRetry(offline: false, retryAfter: Duration(seconds: 5)),
      );
      await pumpOffer(tester, env);

      await tapAndSettle(tester, fr.offerDecline);

      expect(find.text(fr.offerNoticeRetryWait), findsOneWidget);
      expect(textButton(tester, fr.offerAccept).onPressed, isNull);
      expect(textButton(tester, fr.offerDecline).onPressed, isNull);

      await advance(tester, env, 5);

      expect(find.text(fr.offerNoticeRetryWait), findsNothing);
      expect(textButton(tester, fr.offerDecline).onPressed, isNotNull);
    });

    testWidgets('OFFER_EXPIRED : le message du délai écoulé', (tester) async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRefused(OfferFailure.expired));
      await pumpOffer(tester, env);

      await tapAndSettle(tester, fr.offerAccept);

      // L'hôte (écran Disponible) écrit le message ; cet écran ne montre plus rien.
      expect(env.container.read(offerControllerProvider).outcome, OfferOutcome.expired);
      expect(find.text(fr.offerOutcomeExpired), findsNothing);
      expect(button(fr.offerAccept), findsNothing);
    });

    testWidgets('OFFER_ALREADY_ANSWERED et RESOURCE_NOT_FOUND : plus disponible', (tester) async {
      for (final OfferFailure failure in <OfferFailure>[
        OfferFailure.alreadyAnswered,
        OfferFailure.notFound,
      ]) {
        final OfferEnv env = OfferEnv();
        env.gateway.acceptResults.add(OfferAnswerRefused(failure));
        await pumpOffer(tester, env);

        await tapAndSettle(tester, fr.offerAccept);

        expect(
          env.container.read(offerControllerProvider).outcome,
          OfferOutcome.unavailable,
          reason: '$failure',
        );
        expect(button(fr.offerAccept), findsNothing, reason: '$failure');
      }
    });
  });

  group('« Refuser » et fin de proposition', () {
    testWidgets('refusée : l\'écran ne montre ni message ni bouton « Retour »', (tester) async {
      final OfferEnv env = OfferEnv();
      await pumpOffer(tester, env);

      await tapAndSettle(tester, fr.offerDecline);

      expect(env.container.read(offerControllerProvider).outcome, OfferOutcome.declined);
      expect(
        fr.offerOutcomeDeclined,
        'Course refusée. Elle est proposée à un autre tricycle, ou transmise à l’opérateur.',
      );
      expect(find.byType(TextButton), findsNothing);
      expect(find.text(fr.offerOutcomeDeclined), findsNothing);
    });

    testWidgets('délai écoulé en local : aucun appel au cœur, ni message ni bouton', (tester) async {
      final OfferEnv env = OfferEnv();
      await pumpOffer(tester, env);

      await advance(tester, env, 30);

      expect(env.container.read(offerControllerProvider).outcome, OfferOutcome.expired);
      expect(
        fr.offerOutcomeExpired,
        'Délai écoulé. La course est proposée à un autre tricycle, ou transmise à l’opérateur.',
      );
      expect(env.gateway.accepts, isEmpty);
      expect(env.gateway.declines, isEmpty);
      expect(find.byType(TextButton), findsNothing);
      expect(find.text(fr.offerOutcomeExpired), findsNothing);
    });

    testWidgets('aucune proposition (204) : rien à montrer', (tester) async {
      final OfferEnv env = OfferEnv(gateway: FakeOfferGateway()..current = null);
      await pumpOffer(tester, env);

      expect(env.container.read(offerControllerProvider).outcome, OfferOutcome.none);
      expect(find.byType(TextButton), findsNothing);
    });
  });

  group('lecture', () {
    testWidgets('chargement : message et anneau', (tester) async {
      final OfferEnv env = OfferEnv();
      env.gateway.loadGate = Completer<void>();
      await pumpOffer(tester, env, settle: false);
      // Avant la fin de la lecture, l'écran dit ce qu'il fait.
      expect(find.text(fr.offerLoading), findsOneWidget);
      expect(find.byType(CircularProgressIndicator), findsOneWidget);
      expect(button(fr.offerAccept), findsNothing);

      env.gateway.loadGate!.complete();
      await tester.pumpAndSettle();
      expect(find.text(fr.offerLoading), findsNothing);
      expect(button(fr.offerAccept), findsOneWidget);
    });

    testWidgets('sans réseau : lecture impossible puis « Actualiser »', (tester) async {
      final FakeOfferGateway gateway = FakeOfferGateway()
        ..loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      final OfferEnv env = OfferEnv(gateway: gateway);
      await pumpOffer(tester, env);

      expect(find.text(fr.offerLoadFailedOffline), findsOneWidget);
      expect(button(fr.offerAccept), findsNothing);

      gateway.loadError = null;
      await tapAndSettle(tester, fr.offerRefresh);

      expect(find.text(fr.offerTitle), findsOneWidget);
      expect(button(fr.offerAccept), findsOneWidget);
    });

    testWidgets('refus du cœur : texte et référence de support', (tester) async {
      final OfferEnv env = OfferEnv(
        gateway: FakeOfferGateway()..loadError = const ApiProblem(status: 500, traceId: 'trace-7'),
      );
      await pumpOffer(tester, env);

      expect(find.text(fr.offerLoadFailed), findsOneWidget);
      expect(find.text(fr.offerSupportReference('trace-7')), findsOneWidget);
    });
  });

  group('contrastes WCAG AA', () {
    double luminance(Color c) {
      double channel(double v) => v <= 0.03928 ? v / 12.92 : math.pow((v + 0.055) / 1.055, 2.4).toDouble();
      return 0.2126 * channel(c.r) + 0.7152 * channel(c.g) + 0.0722 * channel(c.b);
    }

    double ratio(Color a, Color b) {
      final double la = luminance(a);
      final double lb = luminance(b);
      return (math.max(la, lb) + 0.05) / (math.min(la, lb) + 0.05);
    }

    // Couleurs de l'écran (cartes #262626, bouton inactif #262626 / #B0B3AA).
    const Color card = Color(0xFF262626);
    const Color disabledText = Color(0xFFB0B3AA);

    test('chaque texte atteint 4,5 sur son fond', () {
      final Map<String, double> pairs = <String, double>{
        'blanc sur panneau noir': ratio(FidjuColors.white, FidjuColors.black),
        'blanc sur carte': ratio(FidjuColors.white, card),
        'gris clair sur carte': ratio(FidjuColors.gray200, card),
        'gris clair sur panneau noir': ratio(FidjuColors.gray200, FidjuColors.black),
        'noir sur jaune (Accepter)': ratio(FidjuColors.black, FidjuColors.yellow),
        'blanc sur noir (Refuser)': ratio(FidjuColors.white, FidjuColors.black),
        'bouton inactif': ratio(disabledText, card),
      };
      pairs.forEach((String name, double value) {
        expect(value, greaterThanOrEqualTo(4.5), reason: '$name : $value');
      });
    });

    test('la barre jaune se distingue de son fond (3 au moins)', () {
      expect(ratio(FidjuColors.yellow, const Color(0xFF3A3A3A)), greaterThanOrEqualTo(3));
    });
  });
}
