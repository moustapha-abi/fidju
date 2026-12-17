import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart' show AppLifecycleState;
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import 'auth_fakes.dart';

/// Heure de départ des essais de session.
final DateTime rigStart = DateTime.utc(2026, 12, 17, 9);

/// Renouvellement scripté : chaque appel prend la réponse suivante du [script] (des jetons,
/// un `Completer` qui retient la réponse, ou l'erreur à lever) ; sans script, il réussit.
/// Les valeurs sont fictives. Comme Keycloak, il refuse (`TokenRefreshRejected`) un jeton de
/// renouvellement déjà échangé avec succès : chaque jeton ne sert qu'une fois.
class ScriptedRefresher implements TokenRefresher {
  final List<Object> script = <Object>[];

  /// Nombre d'appels reçus.
  int calls = 0;

  /// Jetons de renouvellement présentés, dans l'ordre.
  final List<String> presented = <String>[];

  final Set<String> _spent = <String>{};

  /// Jetons fictifs du renouvellement numéro [n] (30 jours devant, jeton d'accès de 5 minutes).
  SessionGrant grant(int n) => SessionGrant(
    accessToken: fakeJwt(testUserId),
    refreshToken: 'renouvellement-$n',
    expiresIn: 300,
    refreshExpiresIn: 2592000,
  );

  @override
  Future<SessionGrant> refresh(String refreshToken) async {
    calls++;
    presented.add(refreshToken);
    if (_spent.contains(refreshToken)) throw const TokenRefreshRejected();
    final Object next = script.isEmpty ? grant(calls) : script.removeAt(0);
    final SessionGrant grantReceived;
    if (next is SessionGrant) {
      grantReceived = next;
    } else if (next is Completer<SessionGrant>) {
      grantReceived = await next.future;
    } else {
      throw next;
    }
    _spent.add(refreshToken);
    return grantReceived;
  }
}

/// Faux état du réseau, comme `connectivity_plus` : l'état courant est émis à l'abonnement,
/// puis chaque changement que le test émet par [changes].
class FakeNetwork implements NetworkStatus {
  final StreamController<bool> changes = StreamController<bool>.broadcast();

  /// État courant, émis à chaque nouvel abonnement.
  bool online = true;

  /// Quelqu'un attend le retour du réseau.
  bool get listened => changes.hasListener;

  @override
  Future<bool> get isOnline async => online;

  @override
  Stream<bool> get onlineChanges async* {
    yield online;
    yield* changes.stream;
  }
}

/// Session réelle (`SessionController`) sur un faux stockage, un faux renouvellement, un
/// faux réseau et une horloge que le test avance.
class SessionRig {
  SessionRig({
    bool signedIn = true,
    Duration accessLeft = const Duration(minutes: 4),
    Duration refreshLeft = const Duration(days: 20),
    List<Override> extra = const <Override>[],
  }) : now = rigStart {
    if (signedIn) {
      store.tokens = SessionTokens(
        accessToken: fakeJwt(testUserId),
        refreshToken: 'renouvellement-0',
        accessTokenExpiresAt: now.add(accessLeft),
        refreshTokenExpiresAt: now.add(refreshLeft),
        userId: testUserId,
      );
      store.lastUser = testUserId;
    }
    container = ProviderContainer(
      overrides: <Override>[
        tokenStoreProvider.overrideWithValue(store),
        tokenRefresherProvider.overrideWithValue(refresher),
        sessionClockProvider.overrideWithValue(() => now),
        networkStatusProvider.overrideWithValue(network),
        ...extra,
      ],
    );
  }

  /// Heure de la session : [advance] la fait avancer.
  DateTime now;
  final MemoryTokenStore store = MemoryTokenStore();
  final ScriptedRefresher refresher = ScriptedRefresher();
  final FakeNetwork network = FakeNetwork();
  late final ProviderContainer container;

  SessionController get controller => container.read(sessionControllerProvider.notifier);
  SessionState? get session => container.read(sessionControllerProvider).value;
  Future<SessionState> loaded() => container.read(sessionControllerProvider.future);
  void advance(Duration by) => now = now.add(by);
  void dispose() {
    container.dispose();
    unawaited(network.changes.close());
  }
}

/// Annonce un changement d'état de l'app au framework, comme le système.
Future<void> sendLifecycle(TestWidgetsFlutterBinding binding, AppLifecycleState state) async {
  final ByteData message = const StringCodec().encodeMessage('AppLifecycleState.${state.name}')!;
  await binding.defaultBinaryMessenger.handlePlatformMessage(
    'flutter/lifecycle',
    message,
    (ByteData? _) {},
  );
}

/// L'app passe en arrière-plan, par les états que le système traverse.
Future<void> goToBackground(TestWidgetsFlutterBinding binding) async {
  for (final AppLifecycleState state in <AppLifecycleState>[
    AppLifecycleState.inactive,
    AppLifecycleState.hidden,
    AppLifecycleState.paused,
  ]) {
    await sendLifecycle(binding, state);
  }
}

/// L'app revient au premier plan, par les états que le système traverse.
Future<void> backToForeground(TestWidgetsFlutterBinding binding) async {
  for (final AppLifecycleState state in <AppLifecycleState>[
    AppLifecycleState.hidden,
    AppLifecycleState.inactive,
    AppLifecycleState.resumed,
  ]) {
    await sendLifecycle(binding, state);
  }
}
