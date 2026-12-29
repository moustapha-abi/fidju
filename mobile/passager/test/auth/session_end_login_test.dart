import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:passager/app.dart';
import 'package:passager/app_router.dart';
import 'package:passager/core/router_locations.dart';
import 'package:passager/features/alert/alert_gateway.dart';
import 'package:passager/features/alert/alert_models.dart';
import 'package:passager/features/auth/login_controller.dart';
import 'package:passager/features/auth/login_screen.dart';
import 'package:passager/features/auth/return_location.dart';
import 'package:passager/features/ride/order/order_controller.dart';
import 'package:passager/features/ride/order/order_models.dart' show OrderFailureKind;
import 'package:passager/features/ride/order/ride_api.dart';
import 'package:passager/features/ride/price/price_api.dart';
import 'package:passager/features/ride/price/price_providers.dart';
import 'package:passager/features/ride/price/price_screen.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../features/alert/alert_fakes.dart' show FakeAlertGateway, openAlert, tapInDialog;
import '../features/ride/destination/support.dart'
    show clientReturning, overridesFor, sampleLandmarks, usePhoneSurface;
import '../features/ride/order/support.dart'
    show OrderBackend, listedRide, pumpFrames, ridePage, testEstimateKeys, testKeys;
import '../features/ride/price/support.dart' show GotCall, chooseTrip, problem, tapVisible;
import '../features/ride/tracking/support.dart' show driverJson, trackedRideJson, vehicleJson;
import '../support/auth_fakes.dart' show FakeAuthApi;
import '../support/session_rig.dart';

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

/// L'app passager complète (vrai routeur, vrais écrans, vrai `SessionController`) sur un faux
/// stockage, un faux renouvellement Keycloak et un faux cœur.
class App {
  App(this.rig, this.backend, this.auth);

  final SessionRig rig;
  final OrderBackend backend;
  final FakeAuthApi auth;

  ProviderContainer get container => rig.container;
  GoRouter get router => container.read(appRouterProvider);

  /// Chemins des écrans ouverts, du plus bas au plus haut.
  List<String> get paths => openPaths(router);

  /// Lectures de la liste des courses reçues par le faux cœur.
  int get listReads =>
      backend.listCalls.where((GotCall c) => c.path == ApiOperation.listRides.path).length;
}

Future<App> launch(
  WidgetTester tester, {
  bool signedIn = true,
  Duration accessLeft = const Duration(minutes: 4),
  Duration refreshLeft = const Duration(days: 20),
  OrderBackend? backend,
  List<Override> extra = const <Override>[],
}) async {
  usePhoneSurface(tester);
  final OrderBackend core =
      backend ?? (OrderBackend()..listScript.add(ridePage(<Map<String, Object?>>[])));
  final FakeAuthApi auth = FakeAuthApi();
  final SessionRig rig = SessionRig(
    signedIn: signedIn,
    accessLeft: accessLeft,
    refreshLeft: refreshLeft,
    extra: <Override>[
      rideApiProvider.overrideWith(
        (Ref ref) => RideApi(core.client, runner: ref.watch(sessionRequestRunnerProvider)),
      ),
      priceApiProvider.overrideWithValue(PriceApi(core.client)),
      orderPriceApiProvider.overrideWith(
        (Ref ref) => PriceApi(core.client, runner: ref.watch(sessionRequestRunnerProvider)),
      ),
      orderKeyGeneratorProvider.overrideWithValue(() => testKeys.first),
      estimateKeyGeneratorProvider.overrideWithValue(() => testEstimateKeys.first),
      passengerAuthApiProvider.overrideWithValue(auth),
      ...overridesFor(clientReturning(sampleLandmarks)),
      ...extra,
    ],
  );
  addTearDown(rig.dispose);
  await tester.pumpWidget(
    UncontrolledProviderScope(container: rig.container, child: const PassagerApp()),
  );
  await pumpFrames(tester);
  return App(rig, core, auth);
}

/// Le passager est connecté, l'app part en arrière-plan, et à son retour Keycloak refuse le
/// renouvellement : la session prend fin pendant l'usage.
Future<void> endSessionWhileUsing(WidgetTester tester, App app) async {
  app.rig.refresher.script.add(const TokenRefreshRejected());
  await goToBackground(tester.binding);
  app.rig.advance(const Duration(minutes: 10));
  await backToForeground(tester.binding);
  await pumpFrames(tester);
}

/// Le passager choisit son trajet et son mode de paiement, ouvre « Prix et paiement » et
/// touche « Commander ».
Future<void> openPriceAndOrder(WidgetTester tester, App app) async {
  chooseTrip(app.container);
  app.container.read(paymentChoiceProvider.notifier).choose(PassengerPaymentMethod.wave);
  unawaited(app.router.push<void>('/prix'));
  await tester.pumpAndSettle();
  await tapVisible(tester, find.byKey(const ValueKey<String>('order-button')));
  await pumpFrames(tester);
}

/// Le cœur répond `401` à l'estimation, et Keycloak refuse le renouvellement qui suit : la
/// session prend fin pendant « Commander ».
void endSessionDuringOrder(App app) {
  app.backend.estimateFailure = problem(401);
  app.backend.estimateFailureOnce = true;
  app.rig.refresher.script.add(const TokenRefreshRejected());
}

/// Le passager tape son numéro puis le code reçu, sur l'écran de connexion ouvert.
Future<void> signInThroughScreen(WidgetTester tester) async {
  await tester.enterText(find.byType(TextField), '770000000');
  await tester.tap(find.text(fr.loginSendCode));
  await pumpFrames(tester);
  await tester.enterText(find.byType(TextField), '123456');
  await tester.tap(find.text(fr.loginSubmit));
  await pumpFrames(tester);
}

String? returnTo(WidgetTester tester) => tester.widget<LoginScreen>(find.byType(LoginScreen)).returnTo;

final Finder banner = find.text(fr.loginSessionEndedBanner);

Future<void> unmount(WidgetTester tester) async {
  await tester.pumpWidget(const SizedBox());
  await tester.pump();
}

void main() {
  group('session terminée : l\'écran du numéro s\'ouvre, une seule fois, avec la raison', () {
    testWidgets('jeton de renouvellement échu au démarrage : écran du numéro, bandeau, « retour » mène à l\'accueil', (
      WidgetTester tester,
    ) async {
      final App app = await launch(
        tester,
        accessLeft: const Duration(seconds: -10),
        refreshLeft: const Duration(seconds: -1),
      );

      expect(app.rig.session, const SessionExpired(SessionEndReason.refreshExpired));
      expect(app.rig.refresher.calls, 0);
      // Le routeur a sa configuration : l'accueil est dessous.
      expect(app.paths, <String>['/', loginLocation]);
      expect(find.text(fr.loginPhoneTitle), findsOneWidget);
      expect(banner, findsOneWidget);
      expect(returnTo(tester), '/');

      app.router.pop();
      await pumpFrames(tester);

      expect(app.paths, <String>['/']);
      expect(find.text(fr.homeStatus), findsOneWidget);
      expect(find.byType(LoginScreen), findsNothing);
      expect(tester.takeException(), isNull);
    });

    testWidgets('l\'écran ne se rouvre pas : ni retour au premier plan, ni nouvelle lecture', (
      WidgetTester tester,
    ) async {
      final App app = await launch(
        tester,
        accessLeft: const Duration(seconds: -10),
        refreshLeft: const Duration(seconds: -1),
      );
      app.router.pop();
      await pumpFrames(tester);

      await goToBackground(tester.binding);
      await backToForeground(tester.binding);
      await pumpFrames(tester);
      app.router.go('/destination');
      await pumpFrames(tester);

      expect(find.byType(LoginScreen), findsNothing);
      expect(app.paths, <String>['/destination']);
      expect(app.rig.session, const SessionExpired(SessionEndReason.refreshExpired));
    });

    testWidgets('refus de Keycloak pendant l\'usage : l\'écran s\'ouvre au-dessus de l\'accueil', (
      WidgetTester tester,
    ) async {
      final App app = await launch(tester);
      expect(app.paths, <String>['/']);

      await endSessionWhileUsing(tester, app);

      expect(app.rig.session, const SessionExpired(SessionEndReason.refreshRejected));
      expect(app.paths, <String>['/', loginLocation]);
      expect(banner, findsOneWidget);
      expect(returnTo(tester), '/');
      app.router.pop();
      await pumpFrames(tester);
      expect(app.paths, <String>['/']);
      expect(find.text(fr.homeStatus), findsOneWidget);
    });

    testWidgets('écran ouvert par push (repères) : la route de retour est cet écran, « retour » le montre', (
      WidgetTester tester,
    ) async {
      final App app = await launch(tester);
      unawaited(app.router.push<void>('/destination'));
      await pumpFrames(tester);
      expect(app.paths, <String>['/', '/destination']);
      expect(find.text(fr.destinationTitle), findsOneWidget);

      await endSessionWhileUsing(tester, app);

      expect(app.paths, <String>['/', '/destination', loginLocation]);
      expect(returnTo(tester), '/destination');
      app.router.pop();
      await pumpFrames(tester);
      expect(app.paths, <String>['/', '/destination']);
      expect(find.text(fr.destinationTitle), findsOneWidget);
    });

    testWidgets('écran ouvert par push (prix) : la route de retour est le prix, sans compte', (
      WidgetTester tester,
    ) async {
      final App app = await launch(tester);
      chooseTrip(app.container);
      unawaited(app.router.push<void>('/prix'));
      await tester.pumpAndSettle();
      expect(find.byType(PriceScreen), findsOneWidget);

      await endSessionWhileUsing(tester, app);

      expect(app.paths, <String>['/', '/prix', loginLocation]);
      expect(returnTo(tester), '/prix');
      app.router.pop();
      await pumpFrames(tester);
      expect(find.byType(PriceScreen), findsOneWidget);
    });

    testWidgets('suivi : le message de fin de session est lisible au retour', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend()
        ..listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: 'RECHERCHE')]));
      final App app = await launch(tester, backend: backend);
      expect(app.paths, <String>['/suivi']);
      expect(find.byKey(const ValueKey<String>('tracking-content')), findsOneWidget);

      await endSessionWhileUsing(tester, app);

      expect(app.paths, <String>['/suivi', loginLocation]);
      expect(returnTo(tester), '/suivi');
      app.router.pop();
      await pumpFrames(tester);
      expect(find.byKey(const ValueKey<String>('tracking-session-expired')), findsOneWidget);
      expect(find.text(fr.trackingSessionExpired), findsOneWidget);
      await unmount(tester);
    });

    testWidgets('écran déjà ouvert (flux de « Commander ») : pas de seconde ouverture', (
      WidgetTester tester,
    ) async {
      final App app = await launch(tester);
      unawaited(app.router.push<void>(loginLocationFor('/')));
      await pumpFrames(tester);
      expect(app.paths, <String>['/', loginLocation]);

      await app.rig.controller.endBecause(SessionEndReason.unauthorized);
      await pumpFrames(tester);

      expect(app.paths, <String>['/', loginLocation]);
      expect(find.byType(LoginScreen), findsOneWidget);
      app.router.pop();
      await pumpFrames(tester);
      // La fin de session est traitée : pas de réouverture après le retour.
      expect(app.paths, <String>['/']);
      expect(find.byType(LoginScreen), findsNothing);
    });

    testWidgets('Commander après la fin de session : une seule connexion, la commande en attente repart', (
      WidgetTester tester,
    ) async {
      final App app = await launch(
        tester,
        accessLeft: const Duration(seconds: -10),
        refreshLeft: const Duration(seconds: -1),
      );
      // L'écran du numéro s'est ouvert seul ; le passager revient, choisit son trajet.
      app.router.pop();
      await pumpFrames(tester);
      chooseTrip(app.container);
      app.container.read(paymentChoiceProvider.notifier).choose(PassengerPaymentMethod.wave);
      unawaited(app.router.push<void>('/prix'));
      await tester.pumpAndSettle();

      await tapVisible(tester, find.byKey(const ValueKey<String>('order-button')));
      await pumpFrames(tester);

      // « Commander » ouvre la connexion lui-même : une seule connexion dans la pile.
      expect(app.paths, <String>['/', '/prix', loginLocation]);
      expect(app.container.read(orderProvider).phase, OrderPhase.awaitingLogin);
      expect(app.backend.rides, isEmpty);

      await app.rig.controller.signIn(app.rig.refresher.grant(1));
      await pumpFrames(tester);

      // La commande en attente n'est pas perdue.
      expect(app.backend.rides, hasLength(1));
      expect(app.container.read(orderProvider).phase, OrderPhase.placed);
      await unmount(tester);
    });
  });

  group('session finie pendant « Commander »', () {
    testWidgets('l\'écran du numéro s\'ouvre seul, après la connexion la commande repart seule : une seule course', (
      WidgetTester tester,
    ) async {
      final App app = await launch(tester);
      endSessionDuringOrder(app);

      await openPriceAndOrder(tester, app);

      expect(app.rig.session, const SessionExpired(SessionEndReason.refreshRejected));
      expect(app.paths, <String>['/', '/prix', loginLocation]);
      expect(returnTo(tester), '/prix');
      expect(app.container.read(orderProvider).phase, OrderPhase.awaitingLogin);
      expect(app.backend.rides, isEmpty);

      await signInThroughScreen(tester);

      expect(app.rig.session, isA<SessionSignedIn>());
      expect(app.backend.rides, hasLength(1), reason: 'une seule course, sans second appui');
      expect(app.backend.rides.single.idempotencyKey, testKeys[0]);
      expect(app.container.read(orderProvider).phase, OrderPhase.placed);
      expect(find.byKey(const ValueKey<String>('tracking-content')), findsOneWidget);
      await unmount(tester);
    });

    testWidgets('retour sans se connecter : « Commander » reste possible, une connexion sans rapport ne lance rien', (
      WidgetTester tester,
    ) async {
      final App app = await launch(tester);
      endSessionDuringOrder(app);
      await openPriceAndOrder(tester, app);
      expect(app.paths, <String>['/', '/prix', loginLocation]);

      app.router.pop();
      await pumpFrames(tester);

      final OrderState abandoned = app.container.read(orderProvider);
      expect(abandoned.phase, OrderPhase.failed);
      expect(abandoned.failure, OrderFailureKind.sessionExpired);
      expect(find.text(fr.priceOrderLogin), findsOneWidget);
      expect(app.backend.rides, isEmpty);

      // Une connexion ultérieure sans rapport (hors de l'écran de commande) ne lance rien.
      await app.rig.controller.signIn(app.rig.refresher.grant(7));
      await pumpFrames(tester);
      expect(app.backend.rides, isEmpty);
      await app.rig.controller.signOut();
      await pumpFrames(tester);

      // « Se connecter » rouvre la connexion ; la commande repart au retour.
      await tapVisible(tester, find.byKey(const ValueKey<String>('order-button')));
      await pumpFrames(tester);
      expect(app.paths, <String>['/', '/prix', loginLocation]);
      expect(app.container.read(orderProvider).phase, OrderPhase.awaitingLogin);

      await signInThroughScreen(tester);

      expect(app.backend.rides, hasLength(1));
      expect(app.container.read(orderProvider).phase, OrderPhase.placed);
      await unmount(tester);
    });
  });

  group('pas d\'ouverture de l\'écran du numéro', () {
    testWidgets('première installation : l\'accueil, rien d\'ouvert', (WidgetTester tester) async {
      final App app = await launch(tester, signedIn: false);

      expect(app.rig.session, isA<SessionSignedOut>());
      expect(app.paths, <String>['/']);
      expect(find.byType(LoginScreen), findsNothing);
      expect(find.text(fr.homeStatus), findsOneWidget);
    });

    testWidgets('déconnexion volontaire : l\'écran du numéro ne s\'ouvre pas', (
      WidgetTester tester,
    ) async {
      final App app = await launch(tester);

      await app.rig.controller.signOut();
      await pumpFrames(tester);
      final int callsAfterSignOut = app.rig.refresher.calls;
      await goToBackground(tester.binding);
      app.rig.advance(const Duration(minutes: 10));
      await backToForeground(tester.binding);
      await pumpFrames(tester);

      expect(app.rig.session, isA<SessionSignedOut>());
      expect(app.rig.refresher.calls, callsAfterSignOut, reason: 'plus de renouvellement sans session');
      expect(app.paths, <String>['/']);
      expect(find.byType(LoginScreen), findsNothing);
    });

    testWidgets('compte désactivé : l\'écran du numéro s\'ouvre et le dit', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend()
        ..listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: 'RECHERCHE')]));
      final App app = await launch(tester, backend: backend);
      expect(app.paths, <String>['/suivi']);

      await app.rig.controller.endBecause(SessionEndReason.accountDisabled);
      await pumpFrames(tester);

      expect(app.rig.session, const SessionExpired(SessionEndReason.accountDisabled));
      expect(app.paths, <String>['/suivi', loginLocation]);
      expect(find.byType(LoginScreen), findsOneWidget);
      expect(banner, findsNothing);
      expect(find.text(fr.loginErrorAccountDisabled), findsOneWidget);
      await unmount(tester);
    });

    testWidgets('compte désactivé pendant l\'envoi d\'une alerte : son échec reste à l\'écran, '
        'puis l\'écran du numéro', (WidgetTester tester) async {
      final Map<String, Object?> listed = listedRide(status: 'ACCEPTEE');
      final OrderBackend backend = OrderBackend()
        ..listScript.addAll(<Object>[
          ridePage(<Map<String, Object?>>[listed]),
          ApiResponse(
            status: 200,
            headers: const <String, String>{},
            json: trackedRideJson(
              id: listed['id']! as String,
              driver: driverJson(),
              vehicle: vehicleJson(),
            ),
          ),
        ]);
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..gate = Completer<void>()
        ..answer = () => const AlertRefused(AlertFailure.accountDisabled);
      final App app = await launch(
        tester,
        backend: backend,
        extra: <Override>[alertGatewayProvider.overrideWithValue(gateway)],
      );
      await openAlert(tester);
      await tapInDialog(tester, 'alert-send');

      await app.rig.controller.endBecause(SessionEndReason.accountDisabled);
      await pumpFrames(tester);
      expect(find.byType(LoginScreen), findsNothing);

      gateway.gate!.complete();
      await pumpFrames(tester);
      expect(find.text(fr.alertFailureAccountDisabled), findsOneWidget);
      expect(find.byType(LoginScreen), findsNothing);

      await tapInDialog(tester, 'alert-cancel');
      expect(find.byType(LoginScreen), findsOneWidget);
      expect(find.text(fr.alertFailureAccountDisabled), findsOneWidget);
      expect(find.text(fr.loginErrorAccountDisabled), findsOneWidget);
      await unmount(tester);
    });
  });

  group('reconnexion depuis l\'écran du numéro', () {
    testWidgets('au démarrage : le code saisi ouvre la session et la course en cours est retrouvée', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend()
        ..listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: 'RECHERCHE')]));
      final App app = await launch(
        tester,
        accessLeft: const Duration(seconds: -10),
        refreshLeft: const Duration(seconds: -1),
        backend: backend,
      );
      expect(app.paths, <String>['/', loginLocation]);
      expect(app.listReads, 0);
      expect(banner, findsOneWidget);

      await signInThroughScreen(tester);

      expect(app.rig.session, isA<SessionSignedIn>());
      expect(app.paths, <String>['/suivi']);
      expect(find.byKey(const ValueKey<String>('tracking-content')), findsOneWidget);
      expect(find.text(fr.trackingSearchingTitle), findsOneWidget);
      expect(app.listReads, 1);
      expect(app.container.read(orderProvider).phase, OrderPhase.placed);
      await unmount(tester);
    });

    testWidgets('au démarrage, sans course ouverte : l\'accueil', (WidgetTester tester) async {
      final App app = await launch(
        tester,
        accessLeft: const Duration(seconds: -10),
        refreshLeft: const Duration(seconds: -1),
      );

      await signInThroughScreen(tester);

      expect(app.rig.session, isA<SessionSignedIn>());
      expect(app.paths, <String>['/']);
      expect(find.text(fr.homeStatus), findsOneWidget);
      expect(app.listReads, 1);
    });

    testWidgets('en cours d\'usage, suivi monté : une seule relecture de la liste, le suivi reste', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend()
        ..listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: 'RECHERCHE')]));
      final App app = await launch(tester, backend: backend);
      expect(app.listReads, 1);

      await endSessionWhileUsing(tester, app);
      expect(app.paths, <String>['/suivi', loginLocation]);
      await signInThroughScreen(tester);

      expect(app.rig.session, isA<SessionSignedIn>());
      expect(app.paths, <String>['/suivi']);
      expect(find.byKey(const ValueKey<String>('tracking-content')), findsOneWidget);
      // Le suivi et la reprise demandent la course ensemble : une seule lecture.
      expect(app.listReads, 2);
      await unmount(tester);
    });

    testWidgets('en cours d\'usage, à l\'accueil : la course ouverte est retrouvée', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend()
        ..listScript.addAll(<Object>[
          ridePage(<Map<String, Object?>>[]),
          ridePage(<Map<String, Object?>>[listedRide(status: 'RECHERCHE')]),
        ]);
      final App app = await launch(tester, backend: backend);
      expect(app.paths, <String>['/']);

      await endSessionWhileUsing(tester, app);
      expect(app.paths, <String>['/', loginLocation]);
      await signInThroughScreen(tester);

      expect(app.paths, <String>['/suivi']);
      expect(find.byKey(const ValueKey<String>('tracking-content')), findsOneWidget);
      expect(app.listReads, 2);
      await unmount(tester);
    });

    testWidgets('un passager qui commande n\'est pas déplacé par la course retrouvée', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend()
        ..listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: 'RECHERCHE')]));
      final App app = await launch(
        tester,
        accessLeft: const Duration(seconds: -10),
        refreshLeft: const Duration(seconds: -1),
        backend: backend,
      );
      app.router.pop();
      await pumpFrames(tester);
      chooseTrip(app.container);
      app.container.read(paymentChoiceProvider.notifier).choose(PassengerPaymentMethod.wave);
      unawaited(app.router.push<void>('/prix'));
      await tester.pumpAndSettle();
      await tapVisible(tester, find.byKey(const ValueKey<String>('order-button')));
      await pumpFrames(tester);
      expect(app.container.read(orderProvider).phase, OrderPhase.awaitingLogin);

      await app.rig.controller.signIn(app.rig.refresher.grant(1));
      await pumpFrames(tester);

      // La commande en attente est partie (le cœur répond à `createPassengerRide`) ; la liste
      // des courses n'est pas lue : l'écran n'a pas été déplacé par une reprise.
      expect(app.backend.rides, hasLength(1));
      expect(app.listReads, 0);
      await unmount(tester);
    });
  });
}
