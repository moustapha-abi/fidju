// GENERATED CODE - DO NOT MODIFY BY HAND

part of 'share_controller.dart';

// **************************************************************************
// RiverpodGenerator
// **************************************************************************

// GENERATED CODE - DO NOT MODIFY BY HAND
// ignore_for_file: type=lint, type=warning
/// Partage du trajet par lien SMS (L1-RID-04, issue #822, partie passager 1 ; maquette :
/// proposition 75 du design ; contrat : `createRideShareLink`).
///
/// Règles :
/// - la demande part en appel direct, jamais en file locale : sans réseau, « Envoyer » est
///   inactif, rien n'est gardé sur l'appareil ni renvoyé au retour du réseau ;
/// - une clé d'idempotence par essai, réutilisée telle quelle tant que le numéro est le même et
///   que le cœur n'a pas répondu définitivement ;
/// - **doute gardé** : une demande partie sans réponse verrouille le numéro. Le même numéro et la
///   même clé servent au réessai, aussi après un retour au suivi, jusqu'à un `201` ; un réessai
///   en échec ne lève rien ;
/// - le numéro du proche et la clé restent en mémoire : oubliés à la sortie de l'écran (sauf
///   doute), à la déconnexion et au changement de compte ;
/// - **course finie pour le partage** (hors de `ACCEPTEE` à `EN_COURSE`, ou
///   `409 RIDE_NOT_ACTIVE`) : tout est oublié, doute compris. Tout de suite si l'écran est
///   fermé, sinon à sa fermeture, et au plus tard à « Retour à l'accueil » ([clear]).

@ProviderFor(ShareController)
const shareControllerProvider = ShareControllerProvider._();

/// Partage du trajet par lien SMS (L1-RID-04, issue #822, partie passager 1 ; maquette :
/// proposition 75 du design ; contrat : `createRideShareLink`).
///
/// Règles :
/// - la demande part en appel direct, jamais en file locale : sans réseau, « Envoyer » est
///   inactif, rien n'est gardé sur l'appareil ni renvoyé au retour du réseau ;
/// - une clé d'idempotence par essai, réutilisée telle quelle tant que le numéro est le même et
///   que le cœur n'a pas répondu définitivement ;
/// - **doute gardé** : une demande partie sans réponse verrouille le numéro. Le même numéro et la
///   même clé servent au réessai, aussi après un retour au suivi, jusqu'à un `201` ; un réessai
///   en échec ne lève rien ;
/// - le numéro du proche et la clé restent en mémoire : oubliés à la sortie de l'écran (sauf
///   doute), à la déconnexion et au changement de compte ;
/// - **course finie pour le partage** (hors de `ACCEPTEE` à `EN_COURSE`, ou
///   `409 RIDE_NOT_ACTIVE`) : tout est oublié, doute compris. Tout de suite si l'écran est
///   fermé, sinon à sa fermeture, et au plus tard à « Retour à l'accueil » ([clear]).
final class ShareControllerProvider
    extends $NotifierProvider<ShareController, ShareState> {
  /// Partage du trajet par lien SMS (L1-RID-04, issue #822, partie passager 1 ; maquette :
  /// proposition 75 du design ; contrat : `createRideShareLink`).
  ///
  /// Règles :
  /// - la demande part en appel direct, jamais en file locale : sans réseau, « Envoyer » est
  ///   inactif, rien n'est gardé sur l'appareil ni renvoyé au retour du réseau ;
  /// - une clé d'idempotence par essai, réutilisée telle quelle tant que le numéro est le même et
  ///   que le cœur n'a pas répondu définitivement ;
  /// - **doute gardé** : une demande partie sans réponse verrouille le numéro. Le même numéro et la
  ///   même clé servent au réessai, aussi après un retour au suivi, jusqu'à un `201` ; un réessai
  ///   en échec ne lève rien ;
  /// - le numéro du proche et la clé restent en mémoire : oubliés à la sortie de l'écran (sauf
  ///   doute), à la déconnexion et au changement de compte ;
  /// - **course finie pour le partage** (hors de `ACCEPTEE` à `EN_COURSE`, ou
  ///   `409 RIDE_NOT_ACTIVE`) : tout est oublié, doute compris. Tout de suite si l'écran est
  ///   fermé, sinon à sa fermeture, et au plus tard à « Retour à l'accueil » ([clear]).
  const ShareControllerProvider._()
    : super(
        from: null,
        argument: null,
        retry: null,
        name: r'shareControllerProvider',
        isAutoDispose: false,
        dependencies: null,
        $allTransitiveDependencies: null,
      );

  @override
  String debugGetCreateSourceHash() => _$shareControllerHash();

  @$internal
  @override
  ShareController create() => ShareController();

  /// {@macro riverpod.override_with_value}
  Override overrideWithValue(ShareState value) {
    return $ProviderOverride(
      origin: this,
      providerOverride: $SyncValueProvider<ShareState>(value),
    );
  }
}

String _$shareControllerHash() => r'85f8e6e7a4179d4f994975a6a46d47bea2cde544';

/// Partage du trajet par lien SMS (L1-RID-04, issue #822, partie passager 1 ; maquette :
/// proposition 75 du design ; contrat : `createRideShareLink`).
///
/// Règles :
/// - la demande part en appel direct, jamais en file locale : sans réseau, « Envoyer » est
///   inactif, rien n'est gardé sur l'appareil ni renvoyé au retour du réseau ;
/// - une clé d'idempotence par essai, réutilisée telle quelle tant que le numéro est le même et
///   que le cœur n'a pas répondu définitivement ;
/// - **doute gardé** : une demande partie sans réponse verrouille le numéro. Le même numéro et la
///   même clé servent au réessai, aussi après un retour au suivi, jusqu'à un `201` ; un réessai
///   en échec ne lève rien ;
/// - le numéro du proche et la clé restent en mémoire : oubliés à la sortie de l'écran (sauf
///   doute), à la déconnexion et au changement de compte ;
/// - **course finie pour le partage** (hors de `ACCEPTEE` à `EN_COURSE`, ou
///   `409 RIDE_NOT_ACTIVE`) : tout est oublié, doute compris. Tout de suite si l'écran est
///   fermé, sinon à sa fermeture, et au plus tard à « Retour à l'accueil » ([clear]).

abstract class _$ShareController extends $Notifier<ShareState> {
  ShareState build();
  @$mustCallSuper
  @override
  void runBuild() {
    final created = build();
    final ref = this.ref as $Ref<ShareState, ShareState>;
    final element =
        ref.element
            as $ClassProviderElement<
              AnyNotifier<ShareState, ShareState>,
              ShareState,
              Object?,
              Object?
            >;
    element.handleValue(ref, created);
  }
}
