import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart' show AppLifecycleState;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/auth/session_opening.dart';

import '../support/auth_fakes.dart' show fakeJwt, testUserId;
import '../support/session_rig.dart';

/// Renouvellement de la session à l'ouverture de l'app et au retour au premier plan
/// (L1-ACC-01, ADR 0086 ; contrat, « Durée de session » : à chaque ouverture, même si le jeton
/// d'accès est encore valable). Vrai `SessionController`, faux renouvellement (jetons à usage
/// unique), faux stockage, faux réseau et horloge injectée ; le routeur n'y est pour rien (voir
/// `session_end_login_test.dart`).
void main() {
  final TestWidgetsFlutterBinding binding = TestWidgetsFlutterBinding.ensureInitialized();

  /// Monte le renouvellement à l'ouverture, laisse lire la session, puis laisse partir
  /// ce qui doit partir.
  Future<SessionRig> open({
    bool signedIn = true,
    Duration accessLeft = const Duration(minutes: 4),
    Duration refreshLeft = const Duration(days: 20),
    List<Object> script = const <Object>[],
  }) async {
    final SessionRig rig = SessionRig(
      signedIn: signedIn,
      accessLeft: accessLeft,
      refreshLeft: refreshLeft,
    );
    addTearDown(rig.dispose);
    rig.refresher.script.addAll(script);
    rig.container.read(sessionOpeningProvider);
    await rig.loaded();
    await pumpEventQueue();
    return rig;
  }

  group('à chaque ouverture, même avec un jeton d\'accès valable', () {
    test('au démarrage : un renouvellement, le jeton de renouvellement est remplacé', () async {
      final SessionRig rig = await open(accessLeft: const Duration(minutes: 4));

      expect(rig.refresher.calls, 1);
      expect(rig.refresher.presented, <String>['renouvellement-0']);
      expect(rig.store.tokens!.refreshToken, 'renouvellement-1');
      expect(rig.session, isA<SessionSignedIn>());
    });

    test('à chaque retour au premier plan : un renouvellement, jamais deux fois le même jeton', () async {
      final SessionRig rig = await open(accessLeft: const Duration(minutes: 4));

      for (int i = 0; i < 3; i++) {
        await goToBackground(binding);
        rig.advance(const Duration(seconds: 30));
        await backToForeground(binding);
        await pumpEventQueue();
      }

      expect(rig.refresher.calls, 4);
      expect(rig.refresher.presented, <String>[
        'renouvellement-0',
        'renouvellement-1',
        'renouvellement-2',
        'renouvellement-3',
      ]);
      expect(rig.session, isA<SessionSignedIn>());
    });

    test('inactive puis resumed (volet de notifications, demande d\'autorisation) : aucun appel', () async {
      final SessionRig rig = await open();
      expect(rig.refresher.calls, 1);

      await sendLifecycle(binding, AppLifecycleState.inactive);
      await sendLifecycle(binding, AppLifecycleState.resumed);
      await pumpEventQueue();

      expect(rig.refresher.calls, 1);
    });

    test('la session republiée par le renouvellement n\'en lance pas un autre', () async {
      final SessionRig rig = await open();
      await pumpEventQueue();

      expect(rig.refresher.calls, 1);
    });

    test('un seul renouvellement même si un appel au cœur part en même temps (jeton expiré)', () async {
      final Completer<SessionGrant> gate = Completer<SessionGrant>();
      final SessionRig rig = await open(
        accessLeft: const Duration(seconds: -10),
        script: <Object>[gate],
      );
      expect(rig.refresher.calls, 1);

      final Future<String?> request = rig.controller.accessToken();
      await pumpEventQueue();
      gate.complete(rig.refresher.grant(1));

      expect(await request, isNotNull);
      await pumpEventQueue();
      expect(rig.refresher.calls, 1);
      expect(rig.store.tokens!.refreshToken, 'renouvellement-1');
    });

    for (final bool requestFirst in <bool>[true, false]) {
      test(
        'au retour au premier plan : un seul renouvellement, '
        '${requestFirst ? 'l\'appel au cœur est parti avant' : 'le retour est avant l\'appel'}',
        () async {
          final SessionRig rig = await open();
          expect(rig.refresher.calls, 1);

          await goToBackground(binding);
          rig.advance(const Duration(minutes: 10));
          final Completer<SessionGrant> gate = Completer<SessionGrant>();
          rig.refresher.script.add(gate);

          Future<String?>? request;
          if (requestFirst) request = rig.controller.accessToken();
          await backToForeground(binding);
          await pumpEventQueue();
          if (!requestFirst) request = rig.controller.accessToken();
          await pumpEventQueue();
          expect(rig.refresher.calls, 2);

          gate.complete(rig.refresher.grant(2));
          expect(await request, isNotNull);
          await pumpEventQueue();
          expect(rig.refresher.calls, 2);
          expect(rig.store.tokens!.refreshToken, 'renouvellement-2');
        },
      );
    }

    test('le retour au premier plan pendant un renouvellement n\'en lance pas un second', () async {
      final Completer<SessionGrant> gate = Completer<SessionGrant>();
      final SessionRig rig = await open(script: <Object>[gate]);
      expect(rig.refresher.calls, 1);

      await goToBackground(binding);
      await backToForeground(binding);
      await pumpEventQueue();
      gate.complete(rig.refresher.grant(1));
      await pumpEventQueue();

      expect(rig.refresher.calls, 1);
    });
  });

  group('juste après une connexion', () {
    test('aucun renouvellement : les jetons sont neufs', () async {
      final SessionRig rig = await open(signedIn: false);
      expect(rig.refresher.calls, 0);

      await rig.controller.signIn(rig.refresher.grant(9));
      await pumpEventQueue();
      expect(rig.session, isA<SessionSignedIn>());
      expect(rig.refresher.calls, 0);

      // Même avec un jeton d'accès qui expire sous 60 s : seul le retour au premier plan renouvelle.
      await rig.controller.signOut();
      await rig.controller.signIn(
        SessionGrant(
          accessToken: fakeJwt(testUserId),
          refreshToken: 'renouvellement-9',
          expiresIn: 30,
          refreshExpiresIn: 2592000,
        ),
      );
      await pumpEventQueue();
      expect(rig.refresher.calls, 0);

      await goToBackground(binding);
      await backToForeground(binding);
      await pumpEventQueue();
      expect(rig.refresher.calls, 1);
    });
  });

  group('panne passagère', () {
    final List<Object> failures = <Object>[
      const NetworkUnavailable(NetworkFailure.unreachable),
      const NetworkUnavailable(NetworkFailure.timeout),
      const TokenRefreshUnavailable(),
      TimeoutException('lent'),
    ];

    for (final Object failure in failures) {
      test('${failure.runtimeType} : session gardée, rien d\'affiché, renouvelée au retour du réseau', () async {
        final SessionRig rig = await open(script: <Object>[failure]);

        expect(rig.refresher.calls, 1);
        expect(rig.session, isA<SessionSignedIn>());
        expect(rig.store.tokens!.refreshToken, 'renouvellement-0');
        // Le réseau n'est écouté qu'après la panne.
        expect(rig.network.listened, isTrue);

        // Une perte du réseau ne relance rien ; son retour, une seule fois.
        rig.network.changes.add(false);
        await pumpEventQueue();
        expect(rig.refresher.calls, 1);
        rig.network.changes.add(true);
        await pumpEventQueue();
        expect(rig.refresher.calls, 2);
        expect(rig.session, isA<SessionSignedIn>());
        expect(rig.store.tokens!.refreshToken, 'renouvellement-2');
        expect(rig.network.listened, isFalse);

        rig.network.changes.add(true);
        await pumpEventQueue();
        expect(rig.refresher.calls, 2);
      });
    }

    test('réseau actif et Keycloak en panne : un seul appel jusqu\'à l\'ouverture suivante', () async {
      final SessionRig rig = await open(
        script: List<Object>.filled(10, const TokenRefreshUnavailable()),
      );

      // L'état courant, émis à l'abonnement, ne relance pas : pas de boucle sans pause.
      await pumpEventQueue();
      await pumpEventQueue();
      expect(rig.refresher.calls, 1);
      expect(rig.network.listened, isTrue);

      // Un retour au premier plan relance une fois.
      await goToBackground(binding);
      await backToForeground(binding);
      await pumpEventQueue();
      expect(rig.refresher.calls, 2);
      expect(rig.session, isA<SessionSignedIn>());
    });

    test('une panne qui dure : chaque retour du réseau relance une fois', () async {
      final SessionRig rig = await open(
        script: <Object>[
          const NetworkUnavailable(NetworkFailure.unreachable),
          const TokenRefreshUnavailable(),
        ],
      );
      expect(rig.refresher.calls, 1);

      rig.network.changes.add(false);
      rig.network.changes.add(true);
      await pumpEventQueue();
      expect(rig.refresher.calls, 2);
      expect(rig.session, isA<SessionSignedIn>());
      expect(rig.network.listened, isTrue);

      // Un `true` sans coupure vue sur le nouvel abonnement ne relance rien.
      rig.network.changes.add(true);
      await pumpEventQueue();
      expect(rig.refresher.calls, 2);

      rig.network.changes.add(false);
      rig.network.changes.add(true);
      await pumpEventQueue();
      expect(rig.refresher.calls, 3);
      expect(rig.network.listened, isFalse);
    });

    test('téléphone sans réseau à l\'abonnement : le retour du réseau relance', () async {
      final SessionRig rig = SessionRig()..network.online = false;
      addTearDown(rig.dispose);
      rig.refresher.script.add(const NetworkUnavailable(NetworkFailure.unreachable));
      rig.container.read(sessionOpeningProvider);
      await rig.loaded();
      await pumpEventQueue();
      expect(rig.refresher.calls, 1);

      rig.network.changes.add(true);
      await pumpEventQueue();

      expect(rig.refresher.calls, 2);
    });

    test('l\'ouverture suivante réessaie sans attendre le réseau', () async {
      final SessionRig rig = await open(
        script: <Object>[const NetworkUnavailable(NetworkFailure.unreachable)],
      );
      expect(rig.refresher.calls, 1);

      await goToBackground(binding);
      await backToForeground(binding);
      await pumpEventQueue();

      expect(rig.refresher.calls, 2);
      expect(rig.store.tokens!.refreshToken, 'renouvellement-2');
      // Renouvelée : plus rien n'attend le réseau.
      expect(rig.network.listened, isFalse);
    });

    test('jeton qui expire dans moins de 60 s et renouvellement en panne : session gardée', () async {
      final SessionRig rig = await open(
        accessLeft: const Duration(seconds: 30),
        script: <Object>[const TokenRefreshUnavailable()],
      );

      expect(rig.refresher.calls, 1);
      expect(rig.session, isA<SessionSignedIn>());
      expect(rig.store.tokens, isNotNull);
    });
  });

  group('fin de session', () {
    test('refus de Keycloak : la session est terminée, rien n\'est réessayé', () async {
      final SessionRig rig = await open(script: <Object>[const TokenRefreshRejected()]);

      expect(rig.session, const SessionExpired(SessionEndReason.refreshRejected));
      expect(rig.store.tokens, isNull);
      expect(rig.network.listened, isFalse);

      rig.network.changes.add(false);
      rig.network.changes.add(true);
      await goToBackground(binding);
      await backToForeground(binding);
      await pumpEventQueue();
      expect(rig.refresher.calls, 1);
    });

    test('jeton de renouvellement échu au démarrage : session terminée, aucun appel', () async {
      final SessionRig rig = await open(
        accessLeft: const Duration(seconds: -10),
        refreshLeft: const Duration(seconds: -1),
      );

      expect(rig.session, const SessionExpired(SessionEndReason.refreshExpired));
      expect(rig.refresher.calls, 0);
      expect(rig.network.listened, isFalse);
    });

    test('jeton de renouvellement échu pendant l\'usage : fin de session au retour au premier plan', () async {
      final SessionRig rig = await open();
      expect(rig.refresher.calls, 1);

      await goToBackground(binding);
      rig.advance(const Duration(days: 31));
      await backToForeground(binding);
      await pumpEventQueue();

      expect(rig.session, const SessionExpired(SessionEndReason.refreshExpired));
      expect(rig.refresher.calls, 1);
    });

    test('déconnexion volontaire ou première installation : aucun renouvellement', () async {
      final SessionRig first = await open(signedIn: false);
      expect(first.session, isA<SessionSignedOut>());

      final SessionRig rig = await open();
      expect(rig.refresher.calls, 1);
      await rig.controller.signOut();
      await goToBackground(binding);
      rig.advance(const Duration(minutes: 10));
      await backToForeground(binding);
      await pumpEventQueue();

      expect(first.refresher.calls, 0);
      expect(rig.refresher.calls, 1);
      expect(rig.session, isA<SessionSignedOut>());
    });

    test('la session fermée pendant l\'attente du réseau : l\'attente cesse', () async {
      final SessionRig rig = await open(
        script: <Object>[const NetworkUnavailable(NetworkFailure.unreachable)],
      );
      expect(rig.network.listened, isTrue);

      await rig.controller.signOut();
      await pumpEventQueue();

      expect(rig.network.listened, isFalse);
      rig.network.changes.add(false);
      rig.network.changes.add(true);
      await pumpEventQueue();
      expect(rig.refresher.calls, 1);
    });

    test('compte désactivé : aucun renouvellement ensuite', () async {
      final SessionRig rig = await open();

      await rig.controller.endBecause(SessionEndReason.accountDisabled);
      await goToBackground(binding);
      await backToForeground(binding);
      await pumpEventQueue();

      expect(rig.session, const SessionExpired(SessionEndReason.accountDisabled));
      expect(rig.refresher.calls, 1);
    });
  });

  group('journal', () {
    test('ni jeton ni identifiant n\'est écrit nulle part, en succès comme en panne', () async {
      final List<String> printed = <String>[];
      await runZoned(
        () async {
          await open();
          final SessionRig down = await open(
            script: <Object>[const NetworkUnavailable(NetworkFailure.unreachable)],
          );
          down.network.changes.add(false);
          down.network.changes.add(true);
          await pumpEventQueue();
        },
        zoneSpecification: ZoneSpecification(
          print: (Zone self, ZoneDelegate parent, Zone zone, String line) => printed.add(line),
        ),
      );

      expect(printed.where((String l) => l.contains('renouvellement-')), isEmpty);
      expect(printed.where((String l) => l.contains(testUserId)), isEmpty);
    });
  });
}
