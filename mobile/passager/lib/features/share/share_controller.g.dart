// GENERATED CODE - DO NOT MODIFY BY HAND

part of 'share_controller.dart';

// **************************************************************************
// RiverpodGenerator
// **************************************************************************

// GENERATED CODE - DO NOT MODIFY BY HAND
// ignore_for_file: type=lint, type=warning
/// Partage du trajet par lien, par SMS ou avec une application (L1-RID-04, issue #822 ;
/// maquette : proposition 75 du design ; contrat : `createRideShareLink`).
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
///   fermé, sinon à sa fermeture, et au plus tard à « Retour à l'accueil » ([clear]) ;
/// - **partage avec une application** ([shareWithApp]) : le lien n'est créé qu'au toucher, sans
///   numéro, avec sa propre clé, gardée tant que la feuille de partage ne s'est pas ouverte.
///   L'app ne sait pas si le message est parti et ne l'affirme pas ; un doute sur un SMS reste.

@ProviderFor(ShareController)
const shareControllerProvider = ShareControllerProvider._();

/// Partage du trajet par lien, par SMS ou avec une application (L1-RID-04, issue #822 ;
/// maquette : proposition 75 du design ; contrat : `createRideShareLink`).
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
///   fermé, sinon à sa fermeture, et au plus tard à « Retour à l'accueil » ([clear]) ;
/// - **partage avec une application** ([shareWithApp]) : le lien n'est créé qu'au toucher, sans
///   numéro, avec sa propre clé, gardée tant que la feuille de partage ne s'est pas ouverte.
///   L'app ne sait pas si le message est parti et ne l'affirme pas ; un doute sur un SMS reste.
final class ShareControllerProvider
    extends $NotifierProvider<ShareController, ShareState> {
  /// Partage du trajet par lien, par SMS ou avec une application (L1-RID-04, issue #822 ;
  /// maquette : proposition 75 du design ; contrat : `createRideShareLink`).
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
  ///   fermé, sinon à sa fermeture, et au plus tard à « Retour à l'accueil » ([clear]) ;
  /// - **partage avec une application** ([shareWithApp]) : le lien n'est créé qu'au toucher, sans
  ///   numéro, avec sa propre clé, gardée tant que la feuille de partage ne s'est pas ouverte.
  ///   L'app ne sait pas si le message est parti et ne l'affirme pas ; un doute sur un SMS reste.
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

String _$shareControllerHash() => r'4d3a183a9c0fb5fb6ec0eda33bf196aa48fa50b2';

/// Partage du trajet par lien, par SMS ou avec une application (L1-RID-04, issue #822 ;
/// maquette : proposition 75 du design ; contrat : `createRideShareLink`).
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
///   fermé, sinon à sa fermeture, et au plus tard à « Retour à l'accueil » ([clear]) ;
/// - **partage avec une application** ([shareWithApp]) : le lien n'est créé qu'au toucher, sans
///   numéro, avec sa propre clé, gardée tant que la feuille de partage ne s'est pas ouverte.
///   L'app ne sait pas si le message est parti et ne l'affirme pas ; un doute sur un SMS reste.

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
