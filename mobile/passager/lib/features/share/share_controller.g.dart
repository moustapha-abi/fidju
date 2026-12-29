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
/// - le numéro du proche reste en mémoire : oublié à la sortie de l'écran (sauf doute), à la
///   déconnexion et au changement de compte.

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
/// - le numéro du proche reste en mémoire : oublié à la sortie de l'écran (sauf doute), à la
///   déconnexion et au changement de compte.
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
  /// - le numéro du proche reste en mémoire : oublié à la sortie de l'écran (sauf doute), à la
  ///   déconnexion et au changement de compte.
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

String _$shareControllerHash() => r'cf678e39a92e13621201800962892bbe42b7d9b3';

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
/// - le numéro du proche reste en mémoire : oublié à la sortie de l'écran (sauf doute), à la
///   déconnexion et au changement de compte.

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
