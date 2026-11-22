// GENERATED CODE - DO NOT MODIFY BY HAND

part of 'app_router.dart';

// **************************************************************************
// RiverpodGenerator
// **************************************************************************

// GENERATED CODE - DO NOT MODIFY BY HAND
// ignore_for_file: type=lint, type=warning
/// Routeur de l'app chauffeur.
///
/// Seules les routes déclarées ici existent : toute autre adresse ramène à
/// l'accueil. Les liens profonds du système sont ignorés
/// (`acceptPlatformLinks` reste à faux, voir [createFidjuRouter]). Les gardes
/// de session sont ajoutées par la partie « session et jetons » du socle.

@ProviderFor(appRouter)
const appRouterProvider = AppRouterProvider._();

/// Routeur de l'app chauffeur.
///
/// Seules les routes déclarées ici existent : toute autre adresse ramène à
/// l'accueil. Les liens profonds du système sont ignorés
/// (`acceptPlatformLinks` reste à faux, voir [createFidjuRouter]). Les gardes
/// de session sont ajoutées par la partie « session et jetons » du socle.

final class AppRouterProvider
    extends $FunctionalProvider<GoRouter, GoRouter, GoRouter>
    with $Provider<GoRouter> {
  /// Routeur de l'app chauffeur.
  ///
  /// Seules les routes déclarées ici existent : toute autre adresse ramène à
  /// l'accueil. Les liens profonds du système sont ignorés
  /// (`acceptPlatformLinks` reste à faux, voir [createFidjuRouter]). Les gardes
  /// de session sont ajoutées par la partie « session et jetons » du socle.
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

String _$appRouterHash() => r'a4e1dca36b6cb9fd52a51819e91f446647d12c03';
