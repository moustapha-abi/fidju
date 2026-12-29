import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/account/account_deletion_controller.dart';
import 'package:passager/features/account/account_deletion_state.dart';
import 'package:passager/features/account/account_gateway.dart';

import 'account_fakes.dart';

void main() {
  late AccountRig rig;

  setUp(() async {
    rig = AccountRig();
    addTearDown(rig.session.dispose);
    await rig.session.loaded();
  });

  AccountDeletionController controller() => rig.container.read(accountDeletionProvider.notifier);
  DeletionState state() => rig.container.read(accountDeletionProvider);

  test('un second toucher pendant l\'envoi ne part pas', () async {
    rig.gateway.gate = Completer<void>();
    final Future<void> first = controller().confirm();
    await controller().confirm();
    rig.gateway.gate!.complete();
    await first;

    expect(rig.gateway.keys, hasLength(1));
    expect(IdempotencyKey.isValid(rig.gateway.keys.single), isTrue);
    expect(state().phase, DeletionPhase.done);
  });

  test('sans réseau : rien ne part et rien n\'est gardé', () async {
    rig.network.online = false;
    await controller().confirm();

    expect(rig.gateway.keys, isEmpty);
    expect(state().phase, DeletionPhase.confirming);
    expect(state().doubt, isFalse);
  });

  test('le doute et sa clé restent après la réouverture de l\'écran', () async {
    rig.gateway.answers.addAll(<DeletionResult>[
      const DeletionUnconfirmed(),
      const DeletionAccepted(),
    ]);
    await controller().confirm();
    controller().open();

    expect(state().doubt, isTrue);
    expect(controller().ownsSessionEnd, isTrue);
    await controller().confirm();
    expect(rig.gateway.keys.toSet(), hasLength(1));
  });

  test('un refus définitif sans doute fait prendre une nouvelle clé', () async {
    rig.gateway.answers.addAll(<DeletionResult>[
      const DeletionFailed(keyKept: false),
      const DeletionAccepted(),
    ]);
    await controller().confirm();
    await controller().confirm();

    expect(rig.gateway.keys.toSet(), hasLength(2));
  });

  test('fin de session sans doute : ni effacement, ni reprise de la main', () async {
    rig.gateway.answers.add(const DeletionFailed(keyKept: true));
    await controller().confirm();
    await rig.endSession(SessionEndReason.refreshRejected);
    controller().onSession(rig.session.session);

    expect(rig.wiped, isEmpty);
    expect(controller().ownsSessionEnd, isFalse);
    expect(state().failed, isFalse);
  });

  test('refus 401 au premier envoi : connexion, sans effacement des données', () async {
    rig.gateway.answers.add(const DeletionFailed(keyKept: false));
    rig.gateway.during = () => rig.endSession(SessionEndReason.unauthorized);
    await controller().confirm();

    expect(state().phase, DeletionPhase.closed);
    expect(rig.wiped, isEmpty);
  });

  test('le motif « compte désactivé » est oublié à la connexion suivante', () async {
    rig.gateway.answers.add(const DeletionAlreadyRequested());
    rig.gateway.during = () => rig.endSession(SessionEndReason.accountDisabled);
    await controller().confirm();

    expect(state().phase, DeletionPhase.closed);
    expect(state().accountDisabled, isTrue);
    await rig.session.controller.signIn(
      SessionGrant(
        accessToken: fakeJwt(otherUserId),
        refreshToken: 'renouvellement-autre',
        expiresIn: 300,
        refreshExpiresIn: 2592000,
      ),
    );
    controller().onSession(rig.session.session);

    expect(state().accountDisabled, isFalse);
  });

  test('un autre compte ne reprend ni le doute ni la clé', () async {
    rig.gateway.answers.addAll(<DeletionResult>[
      const DeletionUnconfirmed(),
      const DeletionAccepted(),
    ]);
    await controller().confirm();
    await rig.session.controller.signIn(
      SessionGrant(
        accessToken: fakeJwt(otherUserId),
        refreshToken: 'renouvellement-autre',
        expiresIn: 300,
        refreshExpiresIn: 2592000,
      ),
    );
    controller().onSession(rig.session.session);

    expect(state().doubt, isFalse);
    await controller().confirm();
    expect(rig.gateway.keys.toSet(), hasLength(2));
    expect(rig.wiped, <String>[otherUserId]);
  });
}
