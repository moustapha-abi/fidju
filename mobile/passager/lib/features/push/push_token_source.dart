/// Plateforme de l'installation, telle que l'écrit le contrat (`PushDeviceRegistration`).
enum PushPlatform {
  android('ANDROID'),
  ios('IOS');

  const PushPlatform(this.apiValue);

  final String apiValue;
}

/// Autorisation des notifications, telle que le système la rapporte. Sous Android, « jamais
/// demandée » n'est pas distinguée de « refusée » (voir `NotificationPromptStore`).
enum PushPermission { granted, denied, notDetermined }

/// Jeton push de l'installation et ses renouvellements (L1-NOT-01).
///
/// Le jeton est une donnée personnelle : aucune implémentation ni aucun appelant ne
/// l'écrit dans un journal, une erreur ou un fichier.
abstract interface class PushTokenSource {
  /// `null` : aucune notification push sur cette compilation ([DisabledPushTokenSource]).
  PushPlatform? get platform;

  /// Autorisation actuelle, sans rien demander à l'utilisateur.
  Future<PushPermission> permissionStatus();

  /// Affiche la demande d'autorisation des notifications du système, s'il y a lieu.
  Future<void> requestPermission();

  /// Jeton courant, ou `null` s'il n'est pas encore disponible.
  Future<String?> token();

  /// Nouveaux jetons émis pendant que l'app tourne.
  Stream<String> get tokenRefreshes;

  /// Invalide le jeton de cette installation (déconnexion).
  Future<void> deleteToken();
}

/// Source inactive : compilation sans configuration Firebase. L'app fonctionne
/// normalement, sans notification push.
class DisabledPushTokenSource implements PushTokenSource {
  const DisabledPushTokenSource();

  @override
  PushPlatform? get platform => null;

  @override
  Future<PushPermission> permissionStatus() async => PushPermission.denied;

  @override
  Future<void> requestPermission() async {}

  @override
  Future<String?> token() async => null;

  @override
  Stream<String> get tokenRefreshes => const Stream<String>.empty();

  @override
  Future<void> deleteToken() async {}
}
