// GENERATED CODE - DO NOT MODIFY BY HAND

part of 'app_router.dart';

// **************************************************************************
// RiverpodGenerator
// **************************************************************************

// GENERATED CODE - DO NOT MODIFY BY HAND
// ignore_for_file: type=lint, type=warning
/// Routeur de l'app passager.
///
/// Seules les routes déclarées ici existent : toute autre adresse ramène à
/// l'accueil. Les liens profonds du système sont ignorés
/// (`acceptPlatformLinks` reste à faux, voir [createFidjuRouter]). Les gardes
/// de session ne protègent aucune route avant « Commander » (ADR 0061, point 3) :
/// la connexion (`/connexion`) s'ouvre par `requireSession`.

@ProviderFor(appRouter)
const appRouterProvider = AppRouterProvider._();

/// Routeur de l'app passager.
///
/// Seules les routes déclarées ici existent : toute autre adresse ramène à
/// l'accueil. Les liens profonds du système sont ignorés
/// (`acceptPlatformLinks` reste à faux, voir [createFidjuRouter]). Les gardes
/// de session ne protègent aucune route avant « Commander » (ADR 0061, point 3) :
/// la connexion (`/connexion`) s'ouvre par `requireSession`.

final class AppRouterProvider
    extends $FunctionalProvider<GoRouter, GoRouter, GoRouter>
    with $Provider<GoRouter> {
  /// Routeur de l'app passager.
  ///
  /// Seules les routes déclarées ici existent : toute autre adresse ramène à
  /// l'accueil. Les liens profonds du système sont ignorés
  /// (`acceptPlatformLinks` reste à faux, voir [createFidjuRouter]). Les gardes
  /// de session ne protègent aucune route avant « Commander » (ADR 0061, point 3) :
  /// la connexion (`/connexion`) s'ouvre par `requireSession`.
  const AppRouterProvider._()
    : super(
        from: null,
        argument: null,
        retry: null,
        name: r'appRouterProvider',
        isAutoDispose: false,
        dependencies: null,
        $allTransitiveDependencies: null,
      );

  @override
  String debugGetCreateSourceHash() => _$appRouterHash();

  @$internal
  @override
  $ProviderElement<GoRouter> $createElement($ProviderPointer pointer) =>
      $ProviderElement(pointer);

  @override
  GoRouter create(Ref ref) {
    return appRouter(ref);
  }

  /// {@macro riverpod.override_with_value}
  Override overrideWithValue(GoRouter value) {
    return $ProviderOverride(
      origin: this,
      providerOverride: $SyncValueProvider<GoRouter>(value),
    );
  }
}

String _$appRouterHash() => r'0496deaf36791e6ad929f7f4a283a0f8f730c87c';
