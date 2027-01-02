import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'my_rides_gateway.dart';
import 'my_rides_models.dart';

/// Compte connecté, ou `null` sans session.
String? myRidesUserId(AsyncValue<SessionState> session) => switch (session.value) {
  SessionSignedIn(:final String userId) => userId,
  _ => null,
};

/// État de « Mes courses ».
class MyRidesState {
  const MyRidesState({
    this.ownerId,
    this.rides,
    this.nextCursor,
    this.loading = false,
    this.offline = false,
    this.failure,
    this.loadingMore = false,
    this.moreFailed = false,
  });

  /// Compte pour qui la liste a été lue.
  final String? ownerId;

  /// Courses déjà chargées ; `null` tant qu'aucune lecture n'a réussi.
  final List<MyRide>? rides;

  /// Curseur des courses plus anciennes ; `null` quand il n'y en a plus.
  final String? nextCursor;

  /// Lecture de la première page en cours.
  final bool loading;

  /// Le réseau manque.
  final bool offline;

  /// Échec de la dernière lecture de la première page, hors coupure ([offline]).
  final MyRidesFailure? failure;

  /// Lecture des courses plus anciennes en cours.
  final bool loadingMore;

  /// La lecture des courses plus anciennes a échoué.
  final bool moreFailed;

  /// La même liste, avec les indicateurs donnés.
  MyRidesState copyWith({
    bool? loading,
    bool? offline,
    bool? loadingMore,
    bool? moreFailed,
  }) => MyRidesState(
    ownerId: ownerId,
    rides: rides,
    nextCursor: nextCursor,
    loading: loading ?? this.loading,
    offline: offline ?? this.offline,
    failure: failure,
    loadingMore: loadingMore ?? this.loadingMore,
    moreFailed: moreFailed ?? this.moreFailed,
  );

  @override
  String toString() =>
      'MyRidesState(${rides?.length ?? '-'} courses, loading: $loading, '
      'offline: $offline, failure: ${failure?.name ?? '-'})';
}

/// « Mes courses » (L1-PAY-04).
///
/// - La liste vit en mémoire, pour le compte connecté : rien n'est écrit sur l'appareil. Une
///   déconnexion, une fin de session ou un autre compte l'efface
///   ([myRidesSessionGuardProvider]).
/// - Elle est relue à l'ouverture de l'écran, au retour au premier plan et au retour du réseau.
///   La première page relue remplace tout ce qui était affiché : une course anonymisée ou
///   supprimée côté serveur n'est pas gardée.
/// - Un échec ne retire rien, sauf un refus (`403`) ou une session refusée (`401`).
class MyRidesController extends Notifier<MyRidesState> {
  StreamSubscription<bool>? _network;

  /// Change à chaque nouvelle lecture de la première page et à chaque effacement : une réponse
  /// plus ancienne est ignorée.
  int _request = 0;

  @override
  MyRidesState build() {
    ref.onDispose(hide);
    return const MyRidesState();
  }

  /// L'écran s'affiche (ou revient au premier plan).
  void show() {
    if (!ref.mounted) return;
    _network ??= ref.read(networkStatusProvider).onlineChanges.listen(
      _onNetwork,
      onError: (Object error) {},
    );
    unawaited(load());
  }

  /// L'écran se ferme ou l'app passe en arrière-plan. Ne touche pas à l'état.
  void hide() {
    unawaited(_network?.cancel());
    _network = null;
  }

  /// Oublie la liste ; une lecture en cours sera ignorée.
  void clear() {
    _request++;
    state = const MyRidesState();
  }

  void _onNetwork(bool online) {
    if (!ref.mounted) return;
    if (online) {
      unawaited(load());
    } else if (state.rides != null) {
      state = state.copyWith(offline: true);
    }
  }

  /// Lit, ou relit, la première page.
  Future<void> load() async {
    if (!ref.mounted) return;
    final String? user = myRidesUserId(ref.read(sessionControllerProvider));
    if (user == null) {
      clear();
      return;
    }
    final bool same = state.ownerId == user;
    if (same && state.loading) return;
    final MyRidesState kept = same ? state : const MyRidesState();
    final int request = ++_request;
    state = MyRidesState(
      ownerId: user,
      rides: kept.rides,
      nextCursor: kept.nextCursor,
      loading: true,
      offline: kept.rides != null && kept.offline,
      failure: kept.rides == null ? null : kept.failure,
    );
    final MyRidesResult result = await _fetch();
    if (!_isCurrent(request, user)) return;
    state = switch (result) {
      MyRidesPage(:final List<MyRide> rides, :final String? nextCursor) => MyRidesState(
        ownerId: user,
        rides: rides,
        nextCursor: nextCursor,
      ),
      MyRidesFailed(:final MyRidesFailure failure) => _failed(user, failure, kept),
    };
  }

  /// Ajoute les courses plus anciennes, à la demande du passager.
  Future<void> loadMore() async {
    final MyRidesState before = state;
    final String? cursor = before.nextCursor;
    final String? user = myRidesUserId(ref.read(sessionControllerProvider));
    if (cursor == null || user == null || user != before.ownerId) return;
    if (before.loading || before.loadingMore) return;
    final int request = _request;
    state = before.copyWith(loadingMore: true, moreFailed: false);
    final MyRidesResult result = await _fetch(cursor: cursor);
    if (!_isCurrent(request, user)) return;
    switch (result) {
      case MyRidesPage(:final List<MyRide> rides, :final String? nextCursor):
        final Set<String> known = <String>{for (final MyRide ride in state.rides!) ride.id};
        state = MyRidesState(
          ownerId: user,
          rides: <MyRide>[
            ...state.rides!,
            ...rides.where((MyRide ride) => !known.contains(ride.id)),
          ],
          nextCursor: nextCursor,
        );
      case MyRidesFailed(:final MyRidesFailure failure):
        state = switch (failure) {
          MyRidesFailure.offline => state.copyWith(offline: true, loadingMore: false),
          MyRidesFailure.unavailable => state.copyWith(loadingMore: false, moreFailed: true),
          MyRidesFailure.session ||
          MyRidesFailure.forbidden => MyRidesState(ownerId: user, failure: failure),
        };
    }
  }

  Future<MyRidesResult> _fetch({String? cursor}) async {
    try {
      return await ref.read(myRidesGatewayProvider).fetch(cursor: cursor);
    } on SessionChanged {
      return const MyRidesFailed(MyRidesFailure.session);
    } on Object {
      return const MyRidesFailed(MyRidesFailure.unavailable);
    }
  }

  /// Faux si la réponse est dépassée : autre lecture, liste effacée ou autre compte.
  bool _isCurrent(int request, String user) {
    if (!ref.mounted || request != _request) return false;
    if (myRidesUserId(ref.read(sessionControllerProvider)) == user) return true;
    clear();
    return false;
  }

  static MyRidesState _failed(String user, MyRidesFailure failure, MyRidesState kept) =>
      switch (failure) {
        MyRidesFailure.offline => MyRidesState(
          ownerId: user,
          rides: kept.rides,
          nextCursor: kept.nextCursor,
          offline: true,
        ),
        MyRidesFailure.unavailable => MyRidesState(
          ownerId: user,
          rides: kept.rides,
          nextCursor: kept.nextCursor,
          failure: failure,
        ),
        MyRidesFailure.session ||
        MyRidesFailure.forbidden => MyRidesState(ownerId: user, failure: failure),
      };
}

/// Gardé après la fermeture de l'écran, pour revoir la liste sans réseau.
final NotifierProvider<MyRidesController, MyRidesState> myRidesProvider =
    NotifierProvider<MyRidesController, MyRidesState>(MyRidesController.new);

/// Efface la liste dès que le compte connecté s'en va, écran ouvert ou non. Regardé par la
/// racine de l'app (`app.dart`).
final Provider<void> myRidesSessionGuardProvider = Provider<void>((Ref ref) {
  ref.listen<String?>(sessionControllerProvider.select(myRidesUserId), (
    String? previous,
    String? next,
  ) {
    if (previous != null && previous != next) ref.read(myRidesProvider.notifier).clear();
  });
});
