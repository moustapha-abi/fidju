// `containsSemantics` est déclaré obsolète au profit de `isSemantics` ; la migration est à faire
// avec le reste des tests de l'app quand elle sera décidée.
// ignore_for_file: deprecated_member_use

import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/cancel/cancel_controller.dart';
import 'package:passager/features/cancel/cancel_gateway.dart';
import 'package:passager/features/cancel/cancel_models.dart';
import 'package:passager/features/cancel/cancel_screen.dart';
import 'package:passager/features/cancel/cancel_state.dart';
import 'package:passager/features/ride/tracking/tracked_ride.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../support/capture_fonts.dart';
import '../ride/tracking/support.dart';
import 'cancel_fakes.dart';

void main() {
  final AppLocalizations fr = frTexts();
  late FakeCancelGateway gateway;

  // Vraie police Outfit : les tests utilisent sinon Ahem, dont chaque lettre est aussi large
  // que le corps ; les mesures à 130 % portent sur la vraie mise en page.
  setUpAll(loadCaptureFonts);

  setUp(() => gateway = FakeCancelGateway());

  /// Course annulée telle que le cœur la rend à `cancelRide`.
  CancelResult cancelledAnswer() =>
      CancelDone(TrackedRide.fromJson(trackedRideJson(status: 'ANNULEE', revision: 9)));

  Finder row(CancelReason reason) => find.byKey(ValueKey<String>('cancel-reason-${reason.name}'));

  /// Ouvre l'annulation d'une course au [status], raison [reason] choisie.
  Future<ProviderContainer> openWithReason(
    WidgetTester tester, {
    String status = 'ACCEPTEE',
    CancelReason reason = CancelReason.waitTooLong,
    FakeNetworkStatus? network,
    TrackingBackend? backend,
    double textScale = 1,
  }) async {
    final ProviderContainer container = await pumpCancelTracking(
      tester,
      gateway: gateway,
      network: network,
      backend: backend,
      status: status,
      textScale: textScale,
    );
    await openCancelScreen(
      tester,
      door: status == 'ACCEPTEE' || status == 'SUR_PLACE' ? rideDoorKey : requestDoorKey,
    );
    await chooseReason(tester, reason);
    return container;
  }

  group('portes d\'entrée', () {
    for (final String status in <String>['DEMANDEE', 'RECHERCHE', 'DISPATCH_OPERATEUR']) {
      testWidgets('$status : « Annuler la demande », 60 dp, pas de lien « Annuler »', (
        WidgetTester tester,
      ) async {
        await pumpCancelTracking(tester, gateway: gateway, status: status);

        expect(find.byKey(requestDoorKey), findsOneWidget);
        expect(find.text(fr.cancelRequestButton), findsOneWidget);
        expect(find.byKey(rideDoorKey), findsNothing);
        expect(find.text(fr.cancelRideLink), findsNothing);
        final FidjuButton button = tester.widget<FidjuButton>(find.byKey(requestDoorKey));
        expect(button.variant, FidjuButtonVariant.secondary);
        final Size size = tester.getSize(
          find.descendant(of: find.byKey(requestDoorKey), matching: find.byType(TextButton)),
        );
        expect(size.height, greaterThanOrEqualTo(60));
        // Rien ne part tant que le passager n'a pas confirmé.
        expect(gateway.sent, isEmpty);
      });
    }

    for (final String status in <String>['ACCEPTEE', 'SUR_PLACE']) {
      testWidgets('$status : lien « Annuler » de 48 dp au moins, pas de bouton de demande', (
        WidgetTester tester,
      ) async {
        final SemanticsHandle semantics = tester.ensureSemantics();
        await pumpCancelTracking(tester, gateway: gateway, status: status);

        expect(find.byKey(rideDoorKey), findsOneWidget);
        expect(find.text(fr.cancelRideLink), findsOneWidget);
        expect(find.byKey(requestDoorKey), findsNothing);
        expect(find.text(fr.cancelRequestButton), findsNothing);
        final Size size = tester.getSize(find.byKey(rideDoorKey));
        expect(size.height, greaterThanOrEqualTo(48));
        expect(size.width, greaterThanOrEqualTo(48));
        // Un lecteur d'écran lit « Annuler la course » ; le libellé visible y est contenu.
        expect(find.bySemanticsLabel(fr.cancelRideLinkSemantics), findsOneWidget);
        expect(fr.cancelRideLinkSemantics, contains(fr.cancelRideLink));
        expect(gateway.sent, isEmpty);
        semantics.dispose();
      });
    }

    for (final String status in <String>['EN_COURSE', 'TERMINEE', 'PAYEE', 'ANNULEE']) {
      testWidgets('$status : aucune porte d\'annulation', (WidgetTester tester) async {
        await pumpCancelTracking(tester, gateway: gateway, status: status);

        expect(find.byKey(requestDoorKey), findsNothing);
        expect(find.byKey(rideDoorKey), findsNothing);
        expect(find.text(fr.cancelRequestButton), findsNothing);
        expect(find.text(fr.cancelRideLink), findsNothing);
      });
    }

    testWidgets('la porte disparaît quand la course passe en EN_COURSE', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(status: 'SUR_PLACE', revision: 3, driver: driverJson()),
          trackedRideJson(status: 'EN_COURSE', revision: 4, driver: driverJson()),
        ]);
      await pumpCancelTracking(tester, gateway: gateway, backend: backend);
      expect(find.byKey(rideDoorKey), findsOneWidget);

      await elapse(tester, pollInterval);

      expect(find.byKey(rideDoorKey), findsNothing);
    });

    testWidgets('un double toucher sur la porte n\'ouvre qu\'un seul écran', (
      WidgetTester tester,
    ) async {
      await pumpCancelTracking(tester, gateway: gateway);
      await tester.ensureVisible(find.byKey(rideDoorKey));
      await tester.pump();

      await tester.tap(find.byKey(rideDoorKey));
      await tester.tap(find.byKey(rideDoorKey), warnIfMissed: false);
      await pumpFrames(tester);

      expect(find.byKey(cancelTitleKey), findsOneWidget);
      await tapKey(tester, cancelBackKey);
      expect(find.byKey(cancelTitleKey), findsNothing);
      expect(find.byKey(rideDoorKey), findsOneWidget, reason: 'un seul écran à fermer');
    });
  });

  group('écran de confirmation', () {
    for (final (String status, bool assigned) in <(String, bool)>[
      ('ACCEPTEE', true),
      ('SUR_PLACE', true),
      ('RECHERCHE', false),
      ('DISPATCH_OPERATEUR', false),
    ]) {
      testWidgets('$status : titre, rappel, cinq raisons, bouton inactif, rien d\'envoyé', (
        WidgetTester tester,
      ) async {
        await pumpCancelTracking(tester, gateway: gateway, status: status);
        await openCancelScreen(tester, door: assigned ? rideDoorKey : requestDoorKey);

        final Finder title = find.byKey(cancelTitleKey);
        expect(
          tester.widget<Text>(title).data,
          assigned ? fr.cancelTitleRide : fr.cancelTitleRequest,
        );
        expect(
          tester.widget<Text>(title).data,
          assigned ? 'Annuler la course ?' : 'Annuler la demande ?',
        );
        expect(find.text(fr.cancelQuestion), findsOneWidget);
        // Rappel de la course : arrivée, montant dû, mode ; rien du chauffeur.
        expect(find.byKey(const ValueKey<String>('cancel-summary')), findsOneWidget);
        expect(find.text('Gare routière'), findsOneWidget);
        expect(find.text(fr.trackingSummary('500', 'Wave')), findsOneWidget);
        expect(find.text('Modou'), findsNothing);
        expect(find.textContaining('ZG-0000'), findsNothing);
        expect(find.textContaining('+221'), findsNothing);
        expect(find.byKey(const ValueKey<String>('tracking-driver')), findsNothing);
        // Bouton inactif et la ligne d'état dit pourquoi.
        expect(isButtonActive(tester, cancelConfirmKey), isFalse);
        expect(statusText(tester), fr.cancelHintChoose);
        expect(statusText(tester), 'Choisissez une raison pour pouvoir confirmer.');
        expect(find.text(fr.cancelConfirm), findsOneWidget);
        expect(gateway.sent, isEmpty);
        await tapKey(tester, cancelConfirmKey);
        expect(gateway.sent, isEmpty);
      });
    }

    testWidgets('les cinq raisons de l\'ADR 0084, dans l\'ordre, sans saisie, 56 dp au moins', (
      WidgetTester tester,
    ) async {
      await pumpCancelTracking(tester, gateway: gateway);
      await openCancelScreen(tester);

      const List<String> expected = <String>[
        "J'ai changé d'avis",
        "L'attente est trop longue",
        "Le trajet n'est pas le bon",
        "J'ai trouvé un autre moyen de transport",
        'Autre raison',
      ];
      expect(
        <String>[for (final CancelReason r in CancelReason.values) cancelReasonLabel(fr, r)],
        expected,
      );
      for (final CancelReason reason in CancelReason.values) {
        await tester.ensureVisible(row(reason));
        await tester.pump();
        expect(find.descendant(of: row(reason), matching: find.text(cancelReasonLabel(fr, reason))),
            findsOneWidget);
        final Size size = tester.getSize(row(reason));
        expect(size.height, greaterThanOrEqualTo(56), reason: reason.name);
        expect(size.width, greaterThanOrEqualTo(48), reason: reason.name);
      }
      // Aucun champ de saisie.
      expect(find.byType(TextField), findsNothing);
      expect(find.byType(EditableText), findsNothing);
    });

    testWidgets('boutons de 60 dp au moins, 8 dp entre les deux, « Retour au suivi » actif', (
      WidgetTester tester,
    ) async {
      await pumpCancelTracking(tester, gateway: gateway);
      await openCancelScreen(tester);

      final Rect confirm = tester.getRect(find.byKey(cancelConfirmKey));
      final Rect back = tester.getRect(find.byKey(cancelBackKey));
      expect(confirm.height, greaterThanOrEqualTo(60));
      expect(back.height, greaterThanOrEqualTo(60));
      expect(back.top - confirm.bottom, greaterThanOrEqualTo(8));
      expect(isButtonActive(tester, cancelBackKey), isTrue);
    });

    testWidgets('chaque raison choisie : une seule sélectionnée, bouton actif, suite annoncée', (
      WidgetTester tester,
    ) async {
      final SemanticsHandle semantics = tester.ensureSemantics();
      await pumpCancelTracking(tester, gateway: gateway);
      await openCancelScreen(tester);

      for (final CancelReason reason in CancelReason.values) {
        await chooseReason(tester, reason);

        expect(isButtonActive(tester, cancelConfirmKey), isTrue);
        expect(statusText(tester), fr.cancelHintRide);
        expect(statusText(tester), 'Votre chauffeur sera prévenu.');
        for (final CancelReason other in CancelReason.values) {
          expect(
            tester.getSemantics(row(other)),
            containsSemantics(
              label: cancelReasonLabel(fr, other),
              hasCheckedState: true,
              isChecked: other == reason,
              isInMutuallyExclusiveGroup: true,
            ),
            reason: '${other.name} quand ${reason.name} est choisie',
          );
        }
      }
      expect(gateway.sent, isEmpty);
      semantics.dispose();
    });

    testWidgets('avant l\'attribution, la suite annoncée est l\'arrêt de la demande', (
      WidgetTester tester,
    ) async {
      await pumpCancelTracking(tester, gateway: gateway, status: 'RECHERCHE');
      await openCancelScreen(tester, door: requestDoorKey);

      await chooseReason(tester, CancelReason.changedMind);

      expect(statusText(tester), fr.cancelHintRequest);
      expect(statusText(tester), 'Votre demande de course sera arrêtée.');
    });

    testWidgets('la ligne d\'état, les boutons inactifs et les lignes se lisent au lecteur d\'écran', (
      WidgetTester tester,
    ) async {
      final SemanticsHandle semantics = tester.ensureSemantics();
      await pumpCancelTracking(tester, gateway: gateway);
      await openCancelScreen(tester);

      expect(
        tester.getSemantics(find.byKey(cancelStatusKey)),
        containsSemantics(isLiveRegion: true, label: fr.cancelHintChoose),
      );
      expect(
        tester.getSemantics(find.byKey(cancelConfirmKey)),
        containsSemantics(isButton: true, hasEnabledState: true, isEnabled: false),
      );
      expect(
        tester.getSemantics(find.byKey(cancelBackKey)),
        containsSemantics(isButton: true, hasEnabledState: true, isEnabled: true),
      );
      expect(
        tester.getSemantics(find.byKey(cancelTitleKey)),
        containsSemantics(isHeader: true, label: fr.cancelTitleRide),
      );
      semantics.dispose();
    });

    for (final CancelReason reason in CancelReason.values) {
      testWidgets('${reason.name} : « Confirmer l\'annulation » envoie le libellé comme motif', (
        WidgetTester tester,
      ) async {
        gateway.answer = cancelledAnswer;
        await openWithReason(tester, reason: reason);

        await tapKey(tester, cancelConfirmKey);

        expect(gateway.sent, hasLength(1));
        expect(gateway.sent.single.$1, rideId);
        expect(gateway.sent.single.$2, cancelReasonLabel(fr, reason));
        expect(IdempotencyKey.isValid(gateway.sent.single.$3), isTrue);
      });
    }

    testWidgets('« Retour au suivi » ne fait rien : retour au suivi, rien d\'envoyé', (
      WidgetTester tester,
    ) async {
      await openWithReason(tester);

      await tapKey(tester, cancelBackKey);

      expect(find.byKey(cancelTitleKey), findsNothing);
      expect(find.byKey(rideDoorKey), findsOneWidget);
      expect(gateway.sent, isEmpty);
      // Rouvert, l'écran est neuf : raison vide.
      await openCancelScreen(tester);
      expect(statusText(tester), fr.cancelHintChoose);
    });

    testWidgets('le geste « retour » du système quitte l\'écran sans rien annuler', (
      WidgetTester tester,
    ) async {
      await openWithReason(tester);

      await tester.binding.handlePopRoute();
      await pumpFrames(tester);

      expect(find.byKey(cancelTitleKey), findsNothing);
      expect(find.byKey(rideDoorKey), findsOneWidget);
      expect(gateway.sent, isEmpty);
    });
  });

  group('envoi', () {
    testWidgets('en cours : liste verrouillée, boutons inactifs, « retour » du système bloqué', (
      WidgetTester tester,
    ) async {
      gateway.gate = Completer<void>();
      gateway.answer = cancelledAnswer;
      await openWithReason(tester);

      await tapKey(tester, cancelConfirmKey);

      expect(statusText(tester), fr.cancelSending);
      expect(statusText(tester), 'Annulation en cours…');
      expect(isButtonActive(tester, cancelConfirmKey), isFalse);
      expect(isButtonActive(tester, cancelBackKey), isFalse);
      // Un second toucher et un autre choix sont ignorés.
      await tester.tap(find.byKey(cancelConfirmKey), warnIfMissed: false);
      await tapKey(tester, ValueKey<String>('cancel-reason-${CancelReason.other.name}'));
      await tester.tap(find.byKey(cancelBackKey), warnIfMissed: false);
      await tester.binding.handlePopRoute();
      await pumpFrames(tester);
      expect(find.byKey(cancelTitleKey), findsOneWidget);
      expect(gateway.sent, hasLength(1));

      gateway.gate!.complete();
      await pumpFrames(tester);
      // Le choix pendant l'envoi n'a rien changé : la demande est partie avec la première raison.
      expect(gateway.sent.single.$2, fr.cancelReasonWaitTooLong);
    });

    testWidgets('l\'anneau d\'attente a une piste visible sur le disque noir', (
      WidgetTester tester,
    ) async {
      gateway.gate = Completer<void>();
      await openWithReason(tester);

      await tapKey(tester, cancelConfirmKey);

      final CircularProgressIndicator ring = tester.widget<CircularProgressIndicator>(
        find.descendant(
          of: find.byKey(cancelStatusKey),
          matching: find.byType(CircularProgressIndicator),
        ),
      );
      expect(ring.color, FidjuColors.yellow);
      expect(ring.backgroundColor, isNot(FidjuColors.black), reason: 'piste noire sur disque noir');
      expect(ring.backgroundColor, FidjuColors.gray600);
      gateway.gate!.complete();
      await pumpFrames(tester);
    });

    testWidgets('200 : le suivi dit « Course annulée », l\'écran d\'annulation est fermé', (
      WidgetTester tester,
    ) async {
      gateway.answer = cancelledAnswer;
      await openWithReason(tester);

      await tapKey(tester, cancelConfirmKey);

      expect(find.byKey(cancelTitleKey), findsNothing);
      expect(find.text(fr.trackingCancelledTitle), findsOneWidget);
      expect(find.text('Course annulée'), findsOneWidget);
      expect(find.text(fr.trackingCancelledText), findsOneWidget);
      expect(find.text('Rien ne vous a été débité.'), findsOneWidget);
      expect(find.byKey(rideDoorKey), findsNothing);
      expect(gateway.sent, hasLength(1));
    });

    testWidgets('200 sans course lisible : le suivi relit la course et la montre annulée', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(driver: driverJson(), vehicle: vehicleJson()),
          trackedRideJson(status: 'ANNULEE', revision: 9),
        ]);
      await openWithReason(tester, backend: backend);

      await tapKey(tester, cancelConfirmKey);

      expect(find.text(fr.trackingCancelledTitle), findsOneWidget);
      expect(backend.rideCalls, hasLength(2));
    });
  });

  group('sans réseau', () {
    testWidgets('bandeau « Pas de réseau », bouton inactif, la course n\'est pas annulée, rien de gardé', (
      WidgetTester tester,
    ) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await openWithReason(tester, network: network);

      expect(find.byKey(const ValueKey<String>('cancel-offline')), findsOneWidget);
      expect(find.text('Pas de réseau'), findsOneWidget);
      expect(statusText(tester), fr.cancelOfflineReason);
      expect(
        statusText(tester),
        'Pas de réseau : l\'annulation ne peut pas partir pour le moment. Elle n\'est pas '
        'gardée sur le téléphone : votre course n\'est pas annulée.',
      );
      expect(isButtonActive(tester, cancelConfirmKey), isFalse);
      // Aucune promesse d'envoi ultérieur : le bandeau ancien serait faux ici.
      expect(find.textContaining('retour du réseau'), findsNothing);
      expect(find.textContaining('Vos actions'), findsNothing);
      expect(find.textContaining('seront envoyées'), findsNothing);
      await tapKey(tester, cancelConfirmKey);
      expect(gateway.sent, isEmpty);
      // « Retour au suivi » reste possible.
      expect(isButtonActive(tester, cancelBackKey), isTrue);
    });

    testWidgets('le retour du réseau réactive le bouton, sa perte le désactive', (
      WidgetTester tester,
    ) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await openWithReason(tester, network: network);

      network.changes.add(true);
      await pumpFrames(tester);

      expect(find.byKey(const ValueKey<String>('cancel-offline')), findsNothing);
      expect(isButtonActive(tester, cancelConfirmKey), isTrue);
      expect(statusText(tester), fr.cancelHintRide);

      network.changes.add(false);
      await pumpFrames(tester);
      expect(isButtonActive(tester, cancelConfirmKey), isFalse);
      expect(find.byKey(const ValueKey<String>('cancel-offline')), findsOneWidget);
    });
  });

  group('annulation non confirmée', () {
    for (final (CancelDoubtCause cause, String expected) in <(CancelDoubtCause, String)>[
      (
        CancelDoubtCause.network,
        'FIDJU n\'a pas répondu : nous ne savons pas si l\'annulation est partie. '
            'Touchez « Réessayer l\'envoi ».',
      ),
      (
        CancelDoubtCause.serverBusy,
        'FIDJU est occupé : nous ne savons pas si l\'annulation est partie. '
            'Touchez « Réessayer l\'envoi ».',
      ),
      (
        CancelDoubtCause.inProgress,
        'FIDJU traite déjà l\'annulation. Patientez un instant, puis touchez '
            '« Réessayer l\'envoi ».',
      ),
    ]) {
      testWidgets('${cause.name} : titre, texte de la cause, raison verrouillée, renvoi à l\'identique', (
        WidgetTester tester,
      ) async {
        gateway.answer = () => CancelUnconfirmed(cause);
        await openWithReason(tester);

        await tapKey(tester, cancelConfirmKey);

        expect(tester.widget<Text>(find.byKey(cancelTitleKey)).data, fr.cancelUncertainTitle);
        expect(find.text('Annulation non confirmée'), findsOneWidget);
        expect(statusText(tester), expected);
        expect(find.text(fr.cancelRetry), findsOneWidget);
        expect(find.text('Réessayer l\'envoi'), findsOneWidget);
        expect(find.text(fr.cancelConfirm), findsNothing);
        expect(isButtonActive(tester, cancelConfirmKey), isTrue);
        expect(isButtonActive(tester, cancelBackKey), isTrue);
        // Jamais « la course n'est pas annulée » : la demande a peut-être été reçue.
        expect(find.textContaining('n\'est pas annulée'), findsNothing);
        // La raison reste choisie et verrouillée.
        await tapKey(tester, ValueKey<String>('cancel-reason-${CancelReason.other.name}'));
        expect(gateway.sent, hasLength(1));

        gateway.answer = cancelledAnswer;
        await tapKey(tester, cancelConfirmKey);

        expect(gateway.sent, hasLength(2));
        expect(gateway.sent[1].$3, gateway.sent[0].$3, reason: 'même clé');
        expect(gateway.sent[1].$2, fr.cancelReasonWaitTooLong, reason: 'même raison');
        expect(find.text(fr.trackingCancelledTitle), findsOneWidget);
      });
    }

    testWidgets('sans réseau pendant le doute : texte d\'attente du réseau, bouton inactif', (
      WidgetTester tester,
    ) async {
      final FakeNetworkStatus network = FakeNetworkStatus();
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await openWithReason(tester, network: network);
      await tapKey(tester, cancelConfirmKey);

      network.changes.add(false);
      await pumpFrames(tester);

      expect(find.byKey(const ValueKey<String>('cancel-offline')), findsOneWidget);
      expect(
        statusText(tester),
        'Pas de réseau : nous ne savons pas si l\'annulation est partie. Au retour du '
        'réseau, touchez « Réessayer l\'envoi ».',
      );
      expect(find.textContaining('n\'est pas annulée'), findsNothing);
      expect(isButtonActive(tester, cancelConfirmKey), isFalse);

      network.changes.add(true);
      await pumpFrames(tester);
      expect(isButtonActive(tester, cancelConfirmKey), isTrue);
    });

    testWidgets('« Retour au suivi » sans relecture réussie, puis « Annuler » : le doute est gardé', (
      WidgetTester tester,
    ) async {
      // Relectures : le suivi, puis l'échec du retour au suivi, puis son succès.
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(driver: driverJson(), vehicle: vehicleJson()),
          const NetworkUnavailable(NetworkFailure.unreachable),
          trackedRideJson(driver: driverJson(), vehicle: vehicleJson()),
        ]);
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      final ProviderContainer container = await openWithReason(tester, backend: backend);
      await tapKey(tester, cancelConfirmKey);

      await tapKey(tester, cancelBackKey);

      expect(find.byKey(cancelTitleKey), findsNothing);
      expect(backend.rideCalls, hasLength(2));
      await openCancelScreen(tester);
      expect(tester.widget<Text>(find.byKey(cancelTitleKey)).data, fr.cancelUncertainTitle);
      expect(container.read(cancelControllerProvider).reason, CancelReason.waitTooLong);
      expect(find.text(fr.cancelRetry), findsOneWidget);
      expect(find.textContaining('n\'est pas annulée'), findsNothing);
      gateway.answer = cancelledAnswer;
      final int readsBefore = backend.rideCalls.length;
      await tapKey(tester, cancelBackKey);
      expect(backend.rideCalls.length, greaterThan(readsBefore), reason: 'la course est relue');

      // Relecture réussie : le doute est levé, l'écran s'ouvre à neuf.
      await openCancelScreen(tester);
      expect(tester.widget<Text>(find.byKey(cancelTitleKey)).data, fr.cancelTitleRide);
      expect(statusText(tester), fr.cancelHintChoose);
      expect(container.read(cancelControllerProvider).reason, isNull);
      expect(gateway.sent, hasLength(1));
    });

    testWidgets('le doute survit au renvoi refusé ; le renvoi garde la même clé', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(driver: driverJson(), vehicle: vehicleJson()),
          const NetworkUnavailable(NetworkFailure.unreachable),
        ]);
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.serverBusy);
      await openWithReason(tester, backend: backend);
      await tapKey(tester, cancelConfirmKey);

      gateway.answer = () => const CancelRefused(CancelRefusal.sessionRequired);
      await tapKey(tester, cancelConfirmKey);
      expect(find.byKey(const ValueKey<String>('cancel-refusal')), findsOneWidget);
      await tapKey(tester, cancelBackKey);
      await openCancelScreen(tester);

      expect(tester.widget<Text>(find.byKey(cancelTitleKey)).data, fr.cancelUncertainTitle);
      gateway.answer = cancelledAnswer;
      await tapKey(tester, cancelConfirmKey);
      expect(gateway.sent, hasLength(3));
      expect(gateway.sent.map(((String, String, String) s) => s.$3).toSet(), hasLength(1));
    });
  });

  group('refus', () {
    for (final (CancelRefusal refusal, String first, String resent) in
        <(CancelRefusal, String, String)>[
      (
        CancelRefusal.sessionRequired,
        'Votre session a pris fin. Votre demande n\'a rien annulé. Connectez-vous de nouveau.',
        'Votre session a pris fin. Votre premier envoi a peut-être été enregistré. '
            'Connectez-vous de nouveau pour voir l\'état de votre course.',
      ),
      (
        CancelRefusal.forbidden,
        'Votre compte ne peut pas annuler cette course. Votre demande n\'a rien annulé.',
        'Votre compte ne peut pas annuler cette course. Votre premier envoi a peut-être été '
            'enregistré : touchez « Retour au suivi ».',
      ),
      (
        CancelRefusal.notFound,
        'Cette course est introuvable. Votre demande n\'a rien annulé.',
        'Cette course est introuvable. Votre premier envoi a peut-être été enregistré : '
            'touchez « Retour au suivi ».',
      ),
      (
        CancelRefusal.refused,
        'FIDJU a refusé l\'annulation. Votre demande n\'a rien annulé.',
        'FIDJU a refusé ce nouvel envoi. Votre premier envoi a peut-être été enregistré : '
            'touchez « Retour au suivi ».',
      ),
    ]) {
      testWidgets('${refusal.name} au premier envoi : « Annulation refusée », rien d\'annulé', (
        WidgetTester tester,
      ) async {
        gateway.answer = () => CancelRefused(refusal);
        await openWithReason(tester);

        await tapKey(tester, cancelConfirmKey);

        expect(find.text('Annulation refusée'), findsOneWidget);
        expect(find.text(first), findsOneWidget);
        expect(find.text(fr.cancelBack), findsOneWidget);
        expect(find.text('Annulation non confirmée'), findsNothing);
        final TextButton back = tester.widget<TextButton>(
          find.descendant(of: find.byKey(cancelBackKey), matching: find.byType(TextButton)),
        );
        expect(
          back.style!.backgroundColor!.resolve(<WidgetState>{}),
          FidjuColors.yellow,
          reason: 'jaune, jamais rouge',
        );
        expect(gateway.sent, hasLength(1));
      });

      testWidgets('${refusal.name} reçu au renvoi : « Annulation non confirmée », le premier envoi a peut-être abouti', (
        WidgetTester tester,
      ) async {
        gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
        await openWithReason(tester);
        await tapKey(tester, cancelConfirmKey);

        gateway.answer = () => CancelRefused(refusal);
        await tapKey(tester, cancelConfirmKey);

        expect(find.text('Annulation non confirmée'), findsOneWidget);
        expect(find.text(resent), findsOneWidget);
        expect(find.text('Annulation refusée'), findsNothing);
        expect(find.textContaining('n\'a rien annulé'), findsNothing);
        expect(find.textContaining('n\'a pas été envoyée'), findsNothing);
        expect(gateway.sent, hasLength(2));
        expect(gateway.sent[1].$3, gateway.sent[0].$3);
      });
    }

    testWidgets('409 au premier envoi : « Annulation impossible », « Retour au suivi » relit la course', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(driver: driverJson(), vehicle: vehicleJson()),
          trackedRideJson(status: 'EN_COURSE', revision: 5, driver: driverJson()),
        ]);
      gateway.answer = () => const CancelNotCancellable();
      await openWithReason(tester, backend: backend);

      await tapKey(tester, cancelConfirmKey);

      expect(find.text('Annulation impossible'), findsOneWidget);
      expect(
        find.text(
          'Cette course ne peut plus être annulée : elle est déjà en cours, terminée ou '
          'annulée.',
        ),
        findsOneWidget,
      );
      expect(
        find.text(
          'Le suivi affiche l\'état à jour de votre course. Votre demande n\'a rien annulé.',
        ),
        findsOneWidget,
      );
      expect(backend.rideCalls, hasLength(1));

      await tapKey(tester, cancelBackKey);

      expect(backend.rideCalls, hasLength(2), reason: 'la course est relue');
      expect(find.byKey(rideDoorKey), findsNothing, reason: 'EN_COURSE : plus de porte');
      expect(find.byKey(const ValueKey<String>('tracking-status')), findsOneWidget);
    });

    testWidgets('409 reçu au renvoi : la suite ne dit plus « n\'a rien annulé »', (
      WidgetTester tester,
    ) async {
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await openWithReason(tester);
      await tapKey(tester, cancelConfirmKey);

      gateway.answer = () => const CancelNotCancellable();
      await tapKey(tester, cancelConfirmKey);

      expect(find.text('Annulation impossible'), findsOneWidget);
      expect(
        find.text(
          'Votre premier envoi a peut-être été enregistré. Le suivi affiche l\'état à jour de '
          'votre course.',
        ),
        findsOneWidget,
      );
      expect(find.textContaining('n\'a rien annulé'), findsNothing);
    });
  });

  group('la course change pendant l\'écran', () {
    testWidgets('annulée par le chauffeur : l\'écran se ferme, le suivi dit « Course annulée »', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(driver: driverJson(), vehicle: vehicleJson()),
          trackedRideJson(status: 'ANNULEE', revision: 5),
        ]);
      await openWithReason(tester, backend: backend);

      await elapse(tester, pollInterval);

      expect(find.byKey(cancelTitleKey), findsNothing);
      expect(find.text(fr.trackingCancelledTitle), findsOneWidget);
      expect(gateway.sent, isEmpty);
    });

    testWidgets('la course passe EN_COURSE écran ouvert : le texte reste celui d\'une course', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(driver: driverJson(), vehicle: vehicleJson()),
          trackedRideJson(
            status: 'EN_COURSE',
            revision: 5,
            driver: driverJson(),
            vehicle: vehicleJson(),
          ),
        ]);
      await openWithReason(tester, backend: backend);

      await elapse(tester, pollInterval);

      expect(tester.widget<Text>(find.byKey(cancelTitleKey)).data, fr.cancelTitleRide);
      expect(statusText(tester), fr.cancelHintRide);
      expect(find.text(fr.cancelTitleRequest), findsNothing);
      expect(find.text(fr.cancelHintRequest), findsNothing);
    });

    testWidgets('annulée sous l\'écran pendant l\'envoi : l\'écran se ferme et le parcours est libéré', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(driver: driverJson(), vehicle: vehicleJson()),
          trackedRideJson(status: 'ANNULEE', revision: 5),
        ]);
      gateway.gate = Completer<void>();
      final ProviderContainer container = await openWithReason(tester, backend: backend);
      await tapKey(tester, cancelConfirmKey);
      expect(statusText(tester), fr.cancelSending);

      await elapse(tester, pollInterval);

      expect(find.byKey(cancelTitleKey), findsNothing);
      expect(container.read(cancelControllerProvider.notifier).isOpen, isFalse);
      gateway.gate!.complete();
      await pumpFrames(tester);
      expect(container.read(cancelControllerProvider.notifier).isOpen, isFalse);
    });

    testWidgets('fin de session : l\'écran se ferme, rien n\'est envoyé', (
      WidgetTester tester,
    ) async {
      final ProviderContainer container = await openWithReason(tester);

      (container.read(sessionControllerProvider.notifier) as FakeSession).closeSession();
      await pumpFrames(tester);

      expect(find.byKey(cancelTitleKey), findsNothing);
      expect(container.read(cancelControllerProvider).rideId, isNull);
      expect(gateway.sent, isEmpty);
    });

    testWidgets('un autre compte se connecte : l\'écran se ferme, rien de l\'ancien ne reste', (
      WidgetTester tester,
    ) async {
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      final ProviderContainer container = await openWithReason(tester);
      await tapKey(tester, cancelConfirmKey);

      (container.read(sessionControllerProvider.notifier) as FakeSession).openSession(
        userId: 'u-2',
      );
      await pumpFrames(tester);

      expect(find.byKey(cancelTitleKey), findsNothing);
      final CancelState state = container.read(cancelControllerProvider);
      expect(state.rideId, isNull);
      expect(state.reason, isNull);
      expect(state.doubt, isNull);
    });
  });

  group('texte agrandi à 130 %', () {
    const double scale = 1.3;

    Future<void> expectNoOverflowAndButtonsInFrame(WidgetTester tester) async {
      expect(tester.takeException(), isNull);
      expect(fitsInFrame(tester, find.byKey(cancelBackKey)), isTrue);
      expect(fitsInFrame(tester, find.byKey(cancelStatusKey)), isTrue);
    }

    testWidgets('confirmation sans raison : rien ne déborde, la dernière raison se touche', (
      WidgetTester tester,
    ) async {
      await pumpCancelTracking(tester, gateway: gateway, textScale: scale);
      await openCancelScreen(tester);

      await expectNoOverflowAndButtonsInFrame(tester);
      expect(fitsInFrame(tester, find.byKey(cancelConfirmKey)), isTrue);
      // La zone des choix défile : la dernière raison se montre au-dessus des boutons fixes.
      await tester.ensureVisible(row(CancelReason.other));
      await tester.pump();
      expect(
        tester.getRect(row(CancelReason.other)).bottom,
        lessThanOrEqualTo(tester.getRect(find.byKey(cancelStatusKey)).top),
      );
      await chooseReason(tester, CancelReason.other);
      expect(isButtonActive(tester, cancelConfirmKey), isTrue);
      await expectNoOverflowAndButtonsInFrame(tester);
    });

    testWidgets('sans réseau : bandeau, texte long et boutons tiennent', (
      WidgetTester tester,
    ) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpCancelTracking(tester, gateway: gateway, network: network, textScale: scale);
      await openCancelScreen(tester);

      await expectNoOverflowAndButtonsInFrame(tester);
      expect(fitsInFrame(tester, find.byKey(cancelConfirmKey)), isTrue);
      expect(find.byKey(const ValueKey<String>('cancel-offline')), findsOneWidget);
    });

    testWidgets('annulation non confirmée et refus au renvoi : rien ne déborde', (
      WidgetTester tester,
    ) async {
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await openWithReason(tester, textScale: scale);
      await tapKey(tester, cancelConfirmKey);
      await expectNoOverflowAndButtonsInFrame(tester);
      expect(fitsInFrame(tester, find.byKey(cancelConfirmKey)), isTrue);

      gateway.answer = () => const CancelRefused(CancelRefusal.notFound);
      await tapKey(tester, cancelConfirmKey);
      expect(find.byKey(const ValueKey<String>('cancel-refusal')), findsOneWidget);
      expect(tester.takeException(), isNull);
      expect(fitsInFrame(tester, find.byKey(cancelBackKey)), isTrue);
    });

    testWidgets('refus 409 : rien ne déborde', (WidgetTester tester) async {
      gateway.answer = () => const CancelNotCancellable();
      await openWithReason(tester, textScale: scale);

      await tapKey(tester, cancelConfirmKey);

      expect(tester.takeException(), isNull);
      expect(fitsInFrame(tester, find.byKey(cancelBackKey)), isTrue);
    });

    testWidgets('texte à 200 % : le pied défile au lieu de déborder', (WidgetTester tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpCancelTracking(tester, gateway: gateway, network: network, textScale: 2);
      await openCancelScreen(tester);

      expect(tester.takeException(), isNull);
      await tester.ensureVisible(find.byKey(cancelBackKey));
      await tester.pump();
      expect(fitsInFrame(tester, find.byKey(cancelBackKey)), isTrue);
    });
  });
}
