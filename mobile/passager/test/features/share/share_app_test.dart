import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/share/share_controller.dart';
import 'package:passager/features/share/share_gateway.dart';
import 'package:passager/features/share/share_sheet.dart';
import 'package:passager/features/share/share_state.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import 'share_fakes.dart';

/// « Partager avec une application » (L1-RID-04, partie passager 2).
void main() {
  late FakeShareGateway gateway;
  late FakeShareSheet sheet;
  late FakeNetworkStatus network;
  late AppLocalizations fr;

  setUp(() {
    gateway = FakeShareGateway();
    sheet = FakeShareSheet();
    network = FakeNetworkStatus();
    fr = frTexts();
  });

  group('contrôleur', () {
    Future<(ProviderContainer, ShareController)> start({FakeSession? session}) async {
      final ProviderContainer container = ProviderContainer(
        overrides: <Override>[
          sessionControllerProvider.overrideWith(() => session ?? FakeSession(signedInSession())),
          shareGatewayProvider.overrideWithValue(gateway),
          shareSheetProvider.overrideWithValue(sheet),
          networkStatusProvider.overrideWithValue(network),
        ],
      );
      addTearDown(container.dispose);
      container.listen<ShareState>(shareControllerProvider, (ShareState? a, ShareState b) {});
      await container.read(sessionControllerProvider.future);
      final ShareController controller = container.read(shareControllerProvider.notifier);
      controller.open(rideId);
      await Future<void>.delayed(Duration.zero);
      return (container, controller);
    }

    ShareState read(ProviderContainer c) => c.read(shareControllerProvider);
    Future<void> share(ShareController controller) =>
        controller.shareWithApp(message: (String url) => 'message $url');
    Iterable<String> keys() => gateway.links.map(((String, String) l) => l.$2);

    test('rien n\'est créé avant le toucher ; puis le lien part vers la feuille', () async {
      final (ProviderContainer c, ShareController controller) = await start();
      expect(gateway.links, isEmpty);
      await share(controller);
      expect(gateway.links.single.$1, rideId);
      expect(IdempotencyKey.isValid(gateway.links.single.$2), isTrue);
      expect(gateway.sent, isEmpty);
      expect(sheet.texts, <String>['message $linkUrl']);
      expect(read(c).step, ShareStep.choice);
      expect(read(c).preparing, isFalse);
    });

    test('double toucher : une seule demande', () async {
      gateway.gate = Completer<void>();
      final (ProviderContainer c, ShareController controller) = await start();
      final Future<void> first = share(controller);
      await share(controller);
      expect(read(c).preparing, isTrue);
      gateway.gate!.complete();
      await first;
      expect(gateway.links, hasLength(1));
      expect(sheet.texts, hasLength(1));
    });

    for (final (String name, ShareResult answer) in <(String, ShareResult)>[
      ('réponse perdue', const ShareUnconfirmed()),
      ('erreur du serveur', const ShareServerError()),
    ]) {
      test('$name : rien n\'est partagé, même clé au réessai', () async {
        gateway.linkAnswer = () => answer;
        final (ProviderContainer c, ShareController controller) = await start();
        await share(controller);
        expect(read(c).failure, ShareFailure.error);
        expect(sheet.texts, isEmpty);
        gateway.linkAnswer = null;
        await share(controller);
        expect(keys().toSet(), hasLength(1));
        expect(sheet.texts, hasLength(1));
        expect(read(c).failure, isNull);
      });
    }

    test('lien rejoué sans adresse : rien n\'est partagé, nouvelle clé ensuite', () async {
      gateway.linkAnswer = () => const ShareCreated(smsSent: false);
      final (ProviderContainer c, ShareController controller) = await start();
      await share(controller);
      expect(read(c).failure, ShareFailure.error);
      expect(sheet.texts, isEmpty);
      gateway.linkAnswer = null;
      await share(controller);
      expect(keys().toSet(), hasLength(2));
    });

    test('SMS non parti et sans adresse : « L\'envoi a échoué », nouvelle clé ensuite', () async {
      gateway.answer = () => const ShareCreated(smsSent: false);
      final (ProviderContainer c, ShareController controller) = await start();
      controller.showNumber();
      controller.setPhone(typedPhone);
      await controller.send();
      expect(read(c).step, ShareStep.number);
      expect(read(c).failure, ShareFailure.error);
      await controller.send();
      expect(gateway.sent.map(((String, String, String) s) => s.$3).toSet(), hasLength(2));
    });

    test('nouveau partage après un lien obtenu : nouvelle clé', () async {
      final (_, ShareController controller) = await start();
      await share(controller);
      await share(controller);
      expect(keys().toSet(), hasLength(2));
    });

    test('feuille impossible à ouvrir : la même clé rend le même lien', () async {
      sheet.error = StateError('feuille');
      final (ProviderContainer c, ShareController controller) = await start();
      await share(controller);
      expect(read(c).failure, isNull);
      expect(read(c).preparing, isFalse);
      sheet.error = null;
      await share(controller);
      expect(keys().toSet(), hasLength(1));
    });

    test('trop de demandes : les deux partages sont fermés jusqu\'à la réouverture', () async {
      gateway.linkAnswer = () => const ShareRateLimited();
      final (ProviderContainer c, ShareController controller) = await start();
      await share(controller);
      expect(read(c).failure, ShareFailure.rateLimited);
      expect(read(c).canShareWithApp, isFalse);
      controller.leave();
      await Future<void>.delayed(Duration.zero);
      controller.open(rideId);
      expect(read(c).canShareWithApp, isTrue);
    });

    test('409 : « Partage impossible », rien n\'est partagé', () async {
      gateway.linkAnswer = () => const ShareRideNotActive();
      final (ProviderContainer c, ShareController controller) = await start();
      await share(controller);
      expect(read(c).step, ShareStep.inactive);
      expect(sheet.texts, isEmpty);
    });

    test('sans réseau : rien ne part', () async {
      network.online = false;
      final (ProviderContainer c, ShareController controller) = await start();
      await share(controller);
      expect(read(c).canShareWithApp, isFalse);
      expect(gateway.links, isEmpty);
    });

    test('doute sur un SMS : clé propre pour le lien, le doute reste', () async {
      gateway.answer = () => const ShareUnconfirmed();
      final (ProviderContainer c, ShareController controller) = await start();
      controller.showNumber();
      controller.setPhone(typedPhone);
      await controller.send();
      controller.showChoice();
      await share(controller);
      expect(keys().single, isNot(gateway.sent.single.$3));
      expect(read(c).doubt, isTrue);
      expect(read(c).phone, typedPhone);
      expect(sheet.texts, hasLength(1));
    });

    test('SMS non parti : le lien déjà créé est partagé sans nouvelle demande', () async {
      gateway.answer = () => const ShareCreated(smsSent: false, url: linkUrl);
      final (ProviderContainer c, ShareController controller) = await start();
      controller.showNumber();
      controller.setPhone(typedPhone);
      await controller.send();
      await share(controller);
      expect(read(c).step, ShareStep.notSent);
      expect(gateway.links, isEmpty);
      expect(sheet.texts, <String>['message $linkUrl']);
    });

    test('écran fermé pendant la demande : le lien n\'est pas partagé', () async {
      gateway.gate = Completer<void>();
      final (_, ShareController controller) = await start();
      final Future<void> pending = share(controller);
      controller.leave();
      await Future<void>.delayed(Duration.zero);
      gateway.gate!.complete();
      await pending;
      expect(sheet.texts, isEmpty);
    });

    test('déconnexion pendant la demande : le lien n\'est pas partagé', () async {
      gateway.gate = Completer<void>();
      final FakeSession session = FakeSession(signedInSession());
      final (ProviderContainer c, ShareController controller) = await start(session: session);
      final Future<void> pending = share(controller);
      session.closeSession();
      await Future<void>.delayed(Duration.zero);
      gateway.gate!.complete();
      await pending;
      expect(sheet.texts, isEmpty);
      expect(read(c).rideId, isNull);
    });
  });

  group('écran', () {
    testWidgets('« Préparation du lien… » verrouille le choix, puis la feuille s\'ouvre', (
      WidgetTester tester,
    ) async {
      gateway.gate = Completer<void>();
      await pumpShareTracking(tester, gateway: gateway, sheet: sheet);
      await tapKey(tester, shareDoorKey);
      expect(find.text(fr.shareWithApp), findsOneWidget);
      expect(tester.getSize(find.byKey(withAppKey)).height, greaterThanOrEqualTo(48));
      expect(gateway.links, isEmpty);
      await tapKey(tester, withAppKey);
      expect(statusText(tester), fr.shareLinkPreparing);
      expect(isActive(tester, bySmsKey), isFalse);
      expect(isActive(tester, withAppKey), isFalse);
      gateway.gate!.complete();
      await pumpFrames(tester);
      expect(sheet.texts, <String>[fr.shareMessage(linkUrl)]);
      // L'app n'affirme pas que le message est parti : elle reste sur le choix.
      expect(find.byKey(bySmsKey), findsOneWidget);
      expect(find.text(fr.shareSentTitle), findsNothing);
    });

    testWidgets('échec puis trop de demandes', (WidgetTester tester) async {
      gateway.linkAnswer = () => const ShareServerError();
      await pumpShareTracking(tester, gateway: gateway, sheet: sheet);
      await tapKey(tester, shareDoorKey);
      await tapKey(tester, withAppKey);
      expect(statusText(tester), fr.shareLinkFailed);
      expect(isActive(tester, withAppKey), isTrue);
      gateway.linkAnswer = () => const ShareRateLimited();
      await tapKey(tester, withAppKey);
      expect(statusText(tester), fr.shareRateLimited);
      expect(isActive(tester, bySmsKey), isFalse);
      expect(isActive(tester, withAppKey), isFalse);
    });

    testWidgets('sans réseau : les deux boutons sont inactifs', (WidgetTester tester) async {
      await pumpShareTracking(
        tester,
        gateway: gateway,
        network: FakeNetworkStatus()..online = false,
      );
      await tapKey(tester, shareDoorKey);
      expect(statusText(tester), fr.shareOffline);
      expect(isActive(tester, bySmsKey), isFalse);
      expect(isActive(tester, withAppKey), isFalse);
    });

    testWidgets('SMS non parti : « Partager avec une application » et « Retour au suivi »', (
      WidgetTester tester,
    ) async {
      gateway.answer = () => const ShareCreated(smsSent: false, url: linkUrl);
      await pumpShareTracking(tester, gateway: gateway, sheet: sheet);
      await openNumber(tester);
      await tapKey(tester, sendKey);
      expect(find.text(fr.shareNotSentText), findsOneWidget);
      await tapKey(tester, withAppKey);
      expect(sheet.texts, <String>[fr.shareMessage(linkUrl)]);
      expect(gateway.links, isEmpty);
      await tapKey(tester, backToTrackingKey);
      expect(find.byKey(shareDoorKey), findsOneWidget);
    });

    testWidgets('texte à 200 % : les deux boutons restent atteignables', (
      WidgetTester tester,
    ) async {
      await pumpShareTracking(tester, gateway: gateway, sheet: sheet, textScale: 2);
      await tapKey(tester, shareDoorKey);
      await tapKey(tester, withAppKey);
      expect(sheet.texts, hasLength(1));
      expect(tester.takeException(), isNull);
    });
  });
}
