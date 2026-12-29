import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/share/share_controller.dart';
import 'package:passager/features/share/share_gateway.dart';
import 'package:passager/features/share/share_state.dart';

import 'share_fakes.dart';

void main() {
  late FakeShareGateway gateway;
  late FakeNetworkStatus network;

  setUp(() {
    gateway = FakeShareGateway();
    network = FakeNetworkStatus();
  });

  Future<(ProviderContainer, ShareController)> start({FakeSession? session}) async {
    final ProviderContainer container = ProviderContainer(
      overrides: <Override>[
        sessionControllerProvider.overrideWith(() => session ?? FakeSession(signedInSession())),
        shareGatewayProvider.overrideWithValue(gateway),
        networkStatusProvider.overrideWithValue(network),
      ],
    );
    addTearDown(container.dispose);
    container.listen<ShareState>(shareControllerProvider, (ShareState? a, ShareState b) {});
    await container.read(sessionControllerProvider.future);
    final ShareController controller = container.read(shareControllerProvider.notifier);
    controller.open(rideId);
    controller.showNumber();
    controller.setPhone(typedPhone);
    await Future<void>.delayed(Duration.zero);
    return (container, controller);
  }

  ShareState read(ProviderContainer c) => c.read(shareControllerProvider);
  Iterable<String> keys() => gateway.sent.map(((String, String, String) s) => s.$3);

  test('envoi réussi : numéro normalisé, clé v4, « SMS envoyé »', () async {
    final (ProviderContainer c, ShareController controller) = await start();
    await controller.send();
    expect(gateway.sent.single.$1, rideId);
    expect(gateway.sent.single.$2, sentPhone);
    expect(IdempotencyKey.isValid(gateway.sent.single.$3), isTrue);
    expect(read(c).step, ShareStep.sent);
  });

  test('smsSent faux : « Le SMS n\'est pas parti »', () async {
    gateway.answer = () => const ShareCreated(smsSent: false, url: linkUrl);
    final (ProviderContainer c, ShareController controller) = await start();
    await controller.send();
    expect(read(c).step, ShareStep.notSent);
  });

  test('double toucher pendant l\'envoi : une seule demande', () async {
    gateway.gate = Completer<void>();
    final (ProviderContainer c, ShareController controller) = await start();
    final Future<void> first = controller.send();
    await controller.send();
    expect(read(c).sending, isTrue);
    gateway.gate!.complete();
    await first;
    expect(gateway.sent, hasLength(1));
  });

  test('réponse perdue : doute, numéro verrouillé, même clé au réessai, puis levé', () async {
    gateway.answer = () => const ShareUnconfirmed();
    final (ProviderContainer c, ShareController controller) = await start();
    await controller.send();
    expect(read(c).doubt, isTrue);
    controller.setPhone('77 999 99 99');
    expect(read(c).phone, typedPhone);
    gateway.answer = () => const ShareCreated(smsSent: true, url: linkUrl);
    await controller.send();
    expect(keys().toSet(), hasLength(1));
    expect(gateway.sent.last.$2, sentPhone);
    expect(read(c).doubt, isFalse);
    expect(read(c).step, ShareStep.sent);
  });

  for (final (String name, ShareResult answer) in <(String, ShareResult)>[
    ('erreur du serveur', const ShareServerError()),
    ('trop de demandes', const ShareRateLimited()),
    ('refus', const ShareRefused()),
    ('course plus en cours', const ShareRideNotActive()),
  ]) {
    test('réessai en échec ($name) : le doute et la clé restent', () async {
      gateway.answer = () => const ShareUnconfirmed();
      final (ProviderContainer c, ShareController controller) = await start();
      await controller.send();
      gateway.answer = () => answer;
      await controller.send();
      expect(read(c).doubt, isTrue);
      expect(keys().toSet(), hasLength(1));
    });
  }

  test('trop de demandes : réessai possible sans rien modifier, même clé', () async {
    gateway.answer = () => const ShareRateLimited();
    final (ProviderContainer c, ShareController controller) = await start();
    await controller.send();
    expect(read(c).failure, ShareFailure.rateLimited);
    expect(read(c).canSend, isTrue);
    // Le cœur réapplique sa limite : toujours la même clé.
    await controller.send();
    gateway.answer = () => const ShareCreated(smsSent: true, url: linkUrl);
    await controller.send();
    expect(gateway.sent, hasLength(3));
    expect(keys().toSet(), hasLength(1));
    expect(read(c).step, ShareStep.sent);
  });

  test('réponse perdue puis trop de demandes : réessai possible, même numéro, même clé', () async {
    gateway.answer = () => const ShareUnconfirmed();
    final (ProviderContainer c, ShareController controller) = await start();
    await controller.send();
    expect(read(c).canSend, isTrue);
    gateway.answer = () => const ShareRateLimited();
    await controller.send();
    expect(read(c).doubt, isTrue);
    expect(read(c).canSend, isTrue);
    gateway.answer = () => const ShareCreated(smsSent: true, url: linkUrl);
    await controller.send();
    expect(gateway.sent, hasLength(3));
    expect(gateway.sent.map(((String, String, String) s) => s.$2).toSet(), <String>{sentPhone});
    expect(keys().toSet(), hasLength(1));
    expect(read(c).step, ShareStep.sent);
  });

  test('le doute survit à la sortie de l\'écran : même numéro, même clé', () async {
    gateway.answer = () => const ShareUnconfirmed();
    final (ProviderContainer c, ShareController controller) = await start();
    await controller.send();
    controller.leave();
    await Future<void>.delayed(Duration.zero);
    controller.open(rideId);
    controller.showNumber();
    await Future<void>.delayed(Duration.zero);
    expect(read(c).doubt, isTrue);
    expect(read(c).phone, typedPhone);
    await controller.send();
    expect(keys().toSet(), hasLength(1));
  });

  test('sortie sans doute : numéro oublié, nouvelle clé ensuite', () async {
    gateway.answer = () => const ShareServerError();
    final (ProviderContainer c, ShareController controller) = await start();
    await controller.send();
    controller.leave();
    await Future<void>.delayed(Duration.zero);
    expect(read(c).phone, isEmpty);
    expect(read(c).rideId, isNull);
    controller.open(rideId);
    controller.showNumber();
    controller.setPhone(typedPhone);
    await Future<void>.delayed(Duration.zero);
    await controller.send();
    expect(keys().toSet(), hasLength(2));
  });

  test('erreur du serveur : même clé pour le même numéro, nouvelle pour un autre', () async {
    gateway.answer = () => const ShareServerError();
    final (_, ShareController controller) = await start();
    await controller.send();
    await controller.send();
    expect(keys().toSet(), hasLength(1));
    controller.setPhone('77 000 00 22');
    await controller.send();
    expect(keys().toSet(), hasLength(2));
  });

  test('refus définitif : clé épuisée', () async {
    gateway.answer = () => const ShareRefused();
    final (_, ShareController controller) = await start();
    await controller.send();
    await controller.send();
    expect(keys().toSet(), hasLength(2));
  });

  test('erreur interne : rien n\'est affirmé (doute)', () async {
    gateway.error = StateError('interne');
    final (ProviderContainer c, ShareController controller) = await start();
    await controller.send();
    expect(read(c).doubt, isTrue);
  });

  test('sans réseau : rien ne part, rien ne repart au retour du réseau', () async {
    network.online = false;
    final (ProviderContainer c, ShareController controller) = await start();
    expect(read(c).offline, isTrue);
    await controller.send();
    expect(gateway.sent, isEmpty);
    network
      ..online = true
      ..changes.add(true);
    await Future<void>.delayed(Duration.zero);
    expect(read(c).offline, isFalse);
    expect(gateway.sent, isEmpty);
  });

  test('numéro incomplet : rien ne part', () async {
    final (ProviderContainer c, ShareController controller) = await start();
    controller.setPhone('77 000 00');
    await controller.send();
    expect(gateway.sent, isEmpty);
    controller.checkPhone();
    expect(read(c).failure, ShareFailure.invalidPhone);
  });

  test('déconnexion : numéro, doute et clé oubliés ; réponse tardive ignorée', () async {
    final FakeSession session = FakeSession(signedInSession());
    gateway.gate = Completer<void>();
    final (ProviderContainer c, ShareController controller) = await start(session: session);
    final Future<void> sending = controller.send();
    session.state = const AsyncData<SessionState>(SessionSignedOut());
    await Future<void>.delayed(Duration.zero);
    gateway.gate!.complete();
    await sending;
    expect(read(c).rideId, isNull);
    expect(read(c).phone, isEmpty);
    expect(read(c).step, ShareStep.choice);
  });

  Future<(ProviderContainer, ShareController)> doubtful() async {
    gateway.answer = () => const ShareUnconfirmed();
    final (ProviderContainer c, ShareController controller) = await start();
    await controller.send();
    return (c, controller);
  }

  void expectForgotten(ProviderContainer c) {
    expect(read(c).rideId, isNull);
    expect(read(c).phone, isEmpty);
    expect(read(c).doubt, isFalse);
  }

  test('course finie, écran fermé : numéro, doute et clé oubliés', () async {
    final (ProviderContainer c, ShareController controller) = await doubtful();
    controller.leave();
    await Future<void>.delayed(Duration.zero);
    controller.onRide(rideId, shareable: true);
    expect(read(c).doubt, isTrue);
    controller.onRide(rideId, shareable: false);
    expectForgotten(c);
    controller.open(rideId);
    controller.showNumber();
    controller.setPhone(typedPhone);
    await Future<void>.delayed(Duration.zero);
    await controller.send();
    expect(keys().toSet(), hasLength(2));
  });

  test('course finie, écran ouvert : oubliés à sa fermeture', () async {
    final (ProviderContainer c, ShareController controller) = await doubtful();
    controller.onRide(rideId, shareable: false);
    expect(read(c).doubt, isTrue);
    controller.leave();
    await Future<void>.delayed(Duration.zero);
    expectForgotten(c);
  });

  test('doute puis réessai en 409 « course plus en cours » : oubliés à la fermeture', () async {
    final (ProviderContainer c, ShareController controller) = await doubtful();
    gateway.answer = () => const ShareRideNotActive();
    await controller.send();
    expect(read(c).step, ShareStep.inactive);
    controller.leave();
    await Future<void>.delayed(Duration.zero);
    expectForgotten(c);
  });

  test('« Retour à l\'accueil » : tout est oublié', () async {
    final (ProviderContainer c, ShareController controller) = await doubtful();
    controller.clear();
    expectForgotten(c);
  });

  test('l\'état ne reprend jamais le numéro dans son texte', () async {
    final (ProviderContainer c, _) = await start();
    expect(read(c).toString(), isNot(contains('77')));
  });
}
