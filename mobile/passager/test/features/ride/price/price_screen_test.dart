import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/app.dart';
import 'package:passager/app_router.dart';
import 'package:passager/features/ride/departure/departure_state.dart';
import 'package:passager/features/ride/destination/destination_providers.dart';
import 'package:passager/features/ride/destination/destination_screen.dart';
import 'package:passager/features/ride/destination/landmark.dart';
import 'package:passager/features/ride/price/price_providers.dart';
import 'package:passager/features/ride/price/price_route.dart';
import 'package:passager/features/ride/price/price_screen.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../departure/support.dart';
import '../destination/support.dart';
import '../../../support/auth_fakes.dart' show MemoryTokenStore;
import 'support.dart';

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

const String nbsp = ' ';

/// Un bouton « Commander le tricycle » actif : un bouton de texte qui a une action. Il n'y en a aucun.
Finder activeOrderButton() => find.descendant(
  of: find.byWidgetPredicate((Widget w) => w is TextButton && w.onPressed != null),
  matching: find.text(fr.priceOrder),
);

Finder orderLabel() => find.text(fr.priceOrder);

void main() {
  group('prix affiché', () {
    testWidgets('le tarif du cœur, en francs CFA entiers, et le trajet', (WidgetTester tester) async {
      final FakePriceClient client = pricingAt(500);
      await pumpPrice(tester, client: client);

      expect(find.text(fr.priceTitle), findsOneWidget);
      expect(find.text('500${nbsp}FCFA'), findsOneWidget);
      expect(find.text(fr.priceOfferTitle), findsOneWidget);
      expect(find.text(fr.priceOfferSeats), findsOneWidget);
      expect(find.text(fr.priceOfferFixed), findsOneWidget);
      expect(find.text(fr.departureFromMap), findsOneWidget);
      expect(find.text(fr.departureSectionLabel), findsOneWidget);
      expect(find.text(fr.priceArrivalLabel), findsOneWidget);
      expect(find.text('Gare routière'), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('un tarif modifié par l\'administrateur est suivi, avec groupes de milliers', (
      WidgetTester tester,
    ) async {
      await pumpPrice(tester, client: pricingAt(1500));

      expect(find.text('1${nbsp}500${nbsp}FCFA'), findsOneWidget);
      expect(find.text('500${nbsp}FCFA'), findsNothing);
    });

    testWidgets('départ à la position du téléphone', (WidgetTester tester) async {
      usePhoneSurface(tester);
      await tester.pumpWidget(
        ProviderScope(
          overrides: <Override>[...priceOverrides(pricingAt(500)), ...departureOverrides()],
          child: MaterialApp(
            theme: FidjuTheme.light(),
            locale: const Locale('fr'),
            supportedLocales: AppLocalizations.supportedLocales,
            localizationsDelegates: AppLocalizations.localizationsDelegates,
            home: const PriceScreen(),
          ),
        ),
      );
      final ProviderContainer container = ProviderScope.containerOf(
        tester.element(find.byType(PriceScreen)),
        listen: false,
      );
      await tester.runAsync(() => container.read(departureProvider.notifier).start());
      container.read(destinationSelectionProvider.notifier).select(gare);
      await tester.pumpAndSettle();

      expect(find.text(fr.departureFromPhone), findsOneWidget);
      expect(find.text('500${nbsp}FCFA'), findsOneWidget);
    });

    testWidgets('l\'appel part sans jeton : un visiteur sans compte voit le prix', (
      WidgetTester tester,
    ) async {
      final FakePriceClient client = pricingAt(500);
      await pumpPrice(tester, client: client);

      expect(client.calls, hasLength(1));
      expect(client.calls.single.authenticated, isFalse);
      expect(client.calls.single.idempotencyKey, isNull);
    });
  });

  group('chargement', () {
    testWidgets('phrase qui dit ce qui se passe, pas de prix, commande indiquée indisponible', (
      WidgetTester tester,
    ) async {
      final Completer<ApiResponse> pending = Completer<ApiResponse>();
      await pumpPrice(
        tester,
        client: FakePriceClient((PostedCall call) => pending.future),
        settle: false,
      );

      expect(find.text(fr.priceLoading), findsOneWidget);
      expect(find.textContaining('FCFA'), findsNothing);
      expect(find.text(fr.pricePaymentTitle), findsNothing);
      expect(find.text(fr.priceOrderNeedsPrice), findsOneWidget);
      expect(activeOrderButton(), findsNothing);
    });
  });

  group('mode de paiement : une intention', () {
    testWidgets('Wave, Orange Money grisé « Bientôt » et espèces ; rien n\'est débité', (
      WidgetTester tester,
    ) async {
      await pumpPrice(tester, client: pricingAt(500));

      expect(find.text(fr.pricePaymentTitle), findsOneWidget);
      expect(find.text('Wave'), findsOneWidget);
      expect(find.text('Espèces'), findsOneWidget);
      expect(find.text('Orange Money'), findsOneWidget);
      expect(find.text('Bientôt'), findsOneWidget);
      expect(find.text(fr.pricePaymentIntent), findsOneWidget);
      expect(fr.pricePaymentIntent, "Rien n'est débité maintenant$nbsp: vous payez à l'arrivée.");
    });

    testWidgets('aucun mode choisi d\'avance ; toucher un mode le sélectionne', (
      WidgetTester tester,
    ) async {
      final SemanticsHandle handle = tester.ensureSemantics();
      final ProviderContainer container = await pumpPrice(tester, client: pricingAt(500));
      expect(container.read(paymentChoiceProvider), isNull);
      expect(find.byIcon(Icons.check_circle), findsNothing);

      await tapVisible(tester, find.byKey(const ValueKey<String>('payment-wave')));
      await tester.pump();
      expect(container.read(paymentChoiceProvider), PassengerPaymentMethod.wave);
      expect(find.byIcon(Icons.check_circle), findsOneWidget);

      await tapVisible(tester, find.byKey(const ValueKey<String>('payment-cash')));
      await tester.pump();
      expect(container.read(paymentChoiceProvider), PassengerPaymentMethod.cash);
      expect(find.byIcon(Icons.check_circle), findsOneWidget, reason: 'un seul mode à la fois');
      handle.dispose();
    });

    testWidgets('Orange Money : toucher la ligne ne change aucun choix', (WidgetTester tester) async {
      final ProviderContainer container = await pumpPrice(tester, client: pricingAt(500));
      const Key orange = ValueKey<String>('payment-orange-money');

      await tapVisible(tester, find.byKey(orange));
      await tester.pump();
      expect(container.read(paymentChoiceProvider), isNull);
      expect(find.byIcon(Icons.check_circle), findsNothing);

      await tapVisible(tester, find.byKey(const ValueKey<String>('payment-cash')));
      await tester.pump();
      await tapVisible(tester, find.byKey(orange));
      await tester.pump();
      expect(container.read(paymentChoiceProvider), PassengerPaymentMethod.cash);
      expect(find.text(fr.priceOrderNeedsPayment), findsNothing);
    });

    testWidgets('Orange Money : annoncé « bientôt disponible », désactivé', (
      WidgetTester tester,
    ) async {
      final SemanticsHandle handle = tester.ensureSemantics();
      await pumpPrice(tester, client: pricingAt(500));
      await tester.ensureVisible(find.byKey(const ValueKey<String>('payment-orange-money')));
      await tester.pumpAndSettle();

      expect(fr.pricePaymentOrangeMoneySoonSemantics, 'Orange Money, bientôt disponible');
      expect(
        tester.getSemantics(find.bySemanticsLabel('Orange Money, bientôt disponible')),
        matchesSemantics(
          label: 'Orange Money, bientôt disponible',
          isButton: true,
          hasEnabledState: true,
          isEnabled: false,
          hasTapAction: false,
        ),
      );
      handle.dispose();
    });

    testWidgets('zones tactiles d\'au moins 48 dp (64 dp pour les modes)', (WidgetTester tester) async {
      await pumpPrice(tester, client: pricingAt(500));

      for (final String key in <String>['payment-wave', 'payment-orange-money', 'payment-cash']) {
        final Size size = tester.getSize(find.byKey(ValueKey<String>(key)));
        expect(size.height, greaterThanOrEqualTo(48), reason: key);
        expect(size.width, greaterThanOrEqualTo(48), reason: key);
      }
      for (final Element button in find.byType(TextButton).evaluate()) {
        expect(tester.getSize(find.byWidget(button.widget)).height, greaterThanOrEqualTo(48));
      }
    });
  });

  group('« Commander » : inactif dans cette partie', () {
    testWidgets('sans mode choisi : inactif, avec la raison', (WidgetTester tester) async {
      await pumpPrice(tester, client: pricingAt(500));

      expect(orderLabel(), findsOneWidget);
      expect(find.text(fr.priceOrderNeedsPayment), findsOneWidget);
      expect(activeOrderButton(), findsNothing);
    });

    testWidgets('avec un mode choisi : toujours inactif, la raison disparaît', (
      WidgetTester tester,
    ) async {
      final SemanticsHandle handle = tester.ensureSemantics();
      await pumpPrice(tester, client: pricingAt(500), height: 1400);
      await tapVisible(tester, find.byKey(const ValueKey<String>('payment-cash')));
      await tester.pump();

      expect(orderLabel(), findsOneWidget);
      expect(find.text(fr.priceOrderNeedsPayment), findsNothing);
      expect(find.text(fr.priceOrderNeedsPrice), findsNothing);
      expect(activeOrderButton(), findsNothing);
      expect(find.bySemanticsLabel(fr.priceOrder), findsOneWidget);
      handle.dispose();
    });

    testWidgets('toucher le bouton inactif ne lance aucun appel de plus', (WidgetTester tester) async {
      final FakePriceClient client = pricingAt(500);
      await pumpPrice(tester, client: client);
      await tapVisible(tester, find.byKey(const ValueKey<String>('payment-wave')));
      await tester.pump();

      await tester.tap(orderLabel(), warnIfMissed: false);
      await tester.pumpAndSettle();

      expect(client.calls, hasLength(1), reason: 'seule l\'estimation est demandée');
    });
  });

  group('erreurs', () {
    testWidgets('sans réseau : explique que le prix ne peut pas être calculé, aucun prix inventé', (
      WidgetTester tester,
    ) async {
      await pumpPrice(
        tester,
        client: failingWith(const NetworkUnavailable(NetworkFailure.unreachable)),
      );

      expect(find.text(fr.priceOfflineMessage), findsOneWidget);
      expect(find.text(fr.priceRetry), findsOneWidget);
      expect(find.textContaining('FCFA'), findsNothing);
      expect(find.text(fr.pricePaymentTitle), findsNothing);
      expect(find.text(fr.priceOrderNeedsPrice), findsOneWidget);
      expect(activeOrderButton(), findsNothing);
    });

    testWidgets('serveur lent ou en panne : message général et « Réessayer »', (
      WidgetTester tester,
    ) async {
      for (final Object error in <Object>[
        const NetworkUnavailable(NetworkFailure.timeout),
        problem(500),
        problem(503),
      ]) {
        await pumpPrice(tester, client: failingWith(error));

        expect(find.text(fr.priceFailedMessage), findsOneWidget, reason: '$error');
        expect(find.text(fr.priceRetry), findsOneWidget);
        expect(find.text(fr.priceOfflineMessage), findsNothing);
        expect(find.textContaining('FCFA'), findsNothing);
      }
    });

    testWidgets('« Réessayer » redemande le prix et l\'affiche', (WidgetTester tester) async {
      int attempt = 0;
      final FakePriceClient client = FakePriceClient((PostedCall call) async {
        attempt++;
        if (attempt == 1) throw const NetworkUnavailable(NetworkFailure.unreachable);
        return estimateResponse();
      });
      await pumpPrice(tester, client: client);
      expect(find.text(fr.priceOfflineMessage), findsOneWidget);

      await tester.tap(find.text(fr.priceRetry));
      await tester.pumpAndSettle();

      expect(client.calls, hasLength(2));
      expect(find.text('500${nbsp}FCFA'), findsOneWidget);
      expect(find.text(fr.priceOfflineMessage), findsNothing);
    });

    testWidgets('hors zone : message en clair et proposition de modifier la destination', (
      WidgetTester tester,
    ) async {
      await pumpPrice(
        tester,
        client: failingWith(problem(422, code: 'OUTSIDE_SERVICE_AREA')),
      );

      expect(find.text(fr.priceOutsideMessage), findsOneWidget);
      expect(find.text(fr.priceChangeDestination), findsOneWidget);
      expect(find.text(fr.priceRetry), findsNothing, reason: 'réessayer ne changerait rien');
      expect(find.textContaining('FCFA'), findsNothing);
      expect(find.text(fr.priceOrderNeedsPrice), findsOneWidget);
    });

    testWidgets('limite de débit dépassée : message en français avec le délai', (
      WidgetTester tester,
    ) async {
      await pumpPrice(
        tester,
        client: failingWith(problem(429, code: 'RATE_LIMITED', retryAfter: const Duration(seconds: 30))),
      );

      expect(find.text(fr.priceRateLimitedWait(30)), findsOneWidget);
      expect(
        fr.priceRateLimitedWait(30),
        'Trop de demandes pour le moment. Réessayez dans 30${nbsp}secondes.',
      );
      expect(fr.priceRateLimitedWait(1), contains('1${nbsp}seconde.'));
      expect(find.text(fr.priceRetry), findsOneWidget);
    });

    testWidgets('limite de débit sans délai connu : message sans chiffre', (
      WidgetTester tester,
    ) async {
      await pumpPrice(tester, client: failingWith(problem(429, code: 'RATE_LIMITED')));

      expect(find.text(fr.priceRateLimitedMessage), findsOneWidget);
      expect(find.text(fr.priceRetry), findsOneWidget);
    });

    testWidgets('un délai de 0,4 s est arrondi à 1 seconde', (WidgetTester tester) async {
      await pumpPrice(
        tester,
        client: failingWith(
          problem(429, code: 'RATE_LIMITED', retryAfter: const Duration(milliseconds: 400)),
        ),
      );

      expect(find.text(fr.priceRateLimitedWait(1)), findsOneWidget);
    });

    testWidgets('réponse hors contrat : message général', (WidgetTester tester) async {
      await pumpPrice(
        tester,
        client: FakePriceClient(
          (PostedCall call) async =>
              ApiResponse(status: 201, headers: const <String, String>{}, json: const <String, Object?>{}),
        ),
      );

      expect(find.text(fr.priceFailedMessage), findsOneWidget);
      expect(find.textContaining('FCFA'), findsNothing);
    });
  });

  group('trajet incomplet', () {
    testWidgets('sans départ ni destination : rien n\'est demandé, retour au choix', (
      WidgetTester tester,
    ) async {
      final FakePriceClient client = pricingAt(500);
      await pumpPrice(tester, client: client, withTrip: false);

      expect(find.text(fr.priceIncompleteMessage), findsOneWidget);
      expect(find.text(fr.priceChooseDestination), findsOneWidget);
      expect(client.calls, isEmpty);
      expect(orderLabel(), findsNothing);
    });
  });

  group('lisibilité', () {
    testWidgets('texte agrandi à 200 % : aucun débordement', (WidgetTester tester) async {
      await pumpPrice(tester, client: pricingAt(1500), textScale: 2, height: 1600);
      expect(tester.takeException(), isNull);
      expect(find.text('1${nbsp}500${nbsp}FCFA'), findsOneWidget);
    });

    testWidgets('texte agrandi à 200 % : les messages d\'erreur tiennent aussi', (
      WidgetTester tester,
    ) async {
      await pumpPrice(
        tester,
        client: failingWith(problem(422, code: 'OUTSIDE_SERVICE_AREA')),
        textScale: 2,
      );
      expect(tester.takeException(), isNull);
    });

    testWidgets('pictogrammes doublés d\'un libellé : chaque mode est un bouton nommé', (
      WidgetTester tester,
    ) async {
      final SemanticsHandle handle = tester.ensureSemantics();
      await pumpPrice(tester, client: pricingAt(500));

      expect(find.bySemanticsLabel('Wave'), findsOneWidget);
      expect(find.bySemanticsLabel('Espèces'), findsOneWidget);
      handle.dispose();
    });
  });

  group('parcours depuis la destination', () {
    Future<ProviderContainer> pumpApp(
      WidgetTester tester, {
      required FakePriceClient client,
      FakeLocationReader? reader,
    }) async {
      usePhoneSurface(tester, height: 2400);
      await tester.pumpWidget(
        ProviderScope(
          overrides: <Override>[
            ...overridesFor(clientReturning(sampleLandmarks), reader: reader),
            ...priceOverrides(client),
            // Jetons lus au démarrage (écran d'attente neutre) : faux stockage.
            tokenStoreProvider.overrideWithValue(MemoryTokenStore()),
          ],
          child: const PassagerApp(),
        ),
      );
      await tester.pumpAndSettle();
      final ProviderContainer container = ProviderScope.containerOf(
        tester.element(find.byType(PassagerApp)),
        listen: false,
      );
      container.read(appRouterProvider).go('/destination');
      await tester.pumpAndSettle();
      return container;
    }

    testWidgets('choisir un repère ouvre le prix, « Retour » revient aux repères', (
      WidgetTester tester,
    ) async {
      final FakePriceClient client = pricingAt(500);
      await pumpApp(tester, client: client);
      expect(find.text(fr.destinationTitle), findsOneWidget);

      await tester.tap(find.byKey(const ValueKey<String>('gare')));
      await tester.pumpAndSettle();

      expect(find.text(fr.priceTitle), findsOneWidget);
      expect(find.text('500${nbsp}FCFA'), findsOneWidget);
      expect(find.text(fr.departureFromPhone), findsOneWidget);
      expect(client.calls, hasLength(1));
      expect(client.calls.single.body, <String, Object?>{
        'pickup': GeoPoint(lat: sampleFix.latitude, lng: sampleFix.longitude).toJson(),
        'dropoff': gare.point.toJson(),
      });

      await tester.tap(find.text(fr.destinationBack));
      await tester.pumpAndSettle();

      expect(find.text(fr.destinationTitle), findsOneWidget);
      expect(find.byType(PriceScreen), findsNothing);
    });

    testWidgets('le mode de paiement choisi est gardé au retour sur le prix', (
      WidgetTester tester,
    ) async {
      await pumpApp(tester, client: pricingAt(500));
      await tester.tap(find.byKey(const ValueKey<String>('gare')));
      await tester.pumpAndSettle();
      await tapVisible(tester, find.byKey(const ValueKey<String>('payment-cash')));
      await tester.pump();
      await tester.tap(find.text(fr.destinationBack));
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey<String>('port')));
      await tester.pumpAndSettle();

      expect(find.byIcon(Icons.check_circle), findsOneWidget);
      expect(find.text(fr.priceOrderNeedsPayment), findsNothing);
    });

    testWidgets('hors zone : « Modifier la destination » ramène aux repères', (
      WidgetTester tester,
    ) async {
      await pumpApp(
        tester,
        client: failingWith(problem(422, code: 'OUTSIDE_SERVICE_AREA')),
      );
      await tester.tap(find.byKey(const ValueKey<String>('gare')));
      await tester.pumpAndSettle();
      expect(find.text(fr.priceOutsideMessage), findsOneWidget);

      await tester.tap(find.text(fr.priceChangeDestination));
      await tester.pumpAndSettle();

      expect(find.text(fr.destinationTitle), findsOneWidget);
      expect(find.byType(PriceScreen), findsNothing);
    });

    testWidgets('sans départ : le repère est retenu, le prix attend le départ', (
      WidgetTester tester,
    ) async {
      final FakePriceClient client = pricingAt(500);
      await pumpApp(
        tester,
        client: client,
        reader: FakeLocationReader(access: LocationAccess.notGranted),
      );
      expect(find.text(fr.destinationNeedsDeparture), findsNothing);

      await tester.tap(find.byKey(const ValueKey<String>('gare')));
      await tester.pumpAndSettle();

      expect(find.text(fr.destinationNeedsDeparture), findsOneWidget);
      expect(find.byType(PriceScreen), findsNothing);
      expect(client.calls, isEmpty);
    });

    testWidgets('le prix est accessible sans session à l\'adresse /prix', (WidgetTester tester) async {
      final FakePriceClient client = pricingAt(500);
      final ProviderContainer container = await pumpApp(tester, client: client);

      container.read(appRouterProvider).go(priceRoutePath);
      await tester.pumpAndSettle();

      // Aucun repère choisi : l'écran le dit et ne demande rien.
      expect(find.text(fr.priceIncompleteMessage), findsOneWidget);
      expect(client.calls, isEmpty);

      await tester.tap(find.text(fr.priceChooseDestination));
      await tester.pumpAndSettle();
      expect(find.byType(DestinationScreen), findsOneWidget);
    });
  });
}
