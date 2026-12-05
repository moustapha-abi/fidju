import 'package:chauffeur/features/auth/auth_providers.dart';
import 'package:chauffeur/features/service/close_controller.dart';
import 'package:chauffeur/features/service/close_state.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'service_fakes.dart';

void main() {
  setUpAll(DakarTime.ensureInitialized);

  final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(
    (Ref ref) => ServiceScopeListener(ref),
  );

  /// Service ouvert et fermeture commencée : l'état à vider à la déconnexion.
  Future<ProviderContainer> withOpenShiftAndClosing() async {
    final ProviderContainer c = serviceContainer(
      FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
    );
    c.read(serviceControllerProvider);
    await pumpEventQueue();
    expect(c.read(serviceControllerProvider).phase, ServicePhase.available);
    c.read(closeControllerProvider.notifier).start(demoShift());
    expect(c.read(closeControllerProvider).phase, ClosePhase.odometer);
    return c;
  }

  test('un changement de compte vide le service ouvert et la fermeture en cours', () async {
    final ProviderContainer c = await withOpenShiftAndClosing();

    await c.read(listenerProvider).onUserChanged();

    expect(c.read(closeControllerProvider).phase, ClosePhase.idle);
    expect(c.read(closeControllerProvider).shift, isNull);
    expect(c.read(serviceControllerProvider).shift, isNull);
    expect(c.read(serviceControllerProvider).phase, ServicePhase.loading);
    await pumpEventQueue();
  });

  test('une session expirée vide aussi l’écran : le suivant ne retrouve rien', () async {
    final ProviderContainer c = await withOpenShiftAndClosing();

    await c.read(listenerProvider).onSessionExpired();

    expect(c.read(closeControllerProvider).phase, ClosePhase.idle);
    expect(c.read(serviceControllerProvider).shift, isNull);
    await pumpEventQueue();
  });

  test('l’app chauffeur branche cet écouteur à côté du nettoyage de la session web', () {
    final ProviderContainer c = serviceContainer(FakeShiftGateway());

    final List<UserScopeListener> listeners = c.read(chauffeurUserScopeListeners);

    expect(listeners.whereType<ServiceScopeListener>(), hasLength(1));
    expect(listeners, hasLength(2));
  });
}
