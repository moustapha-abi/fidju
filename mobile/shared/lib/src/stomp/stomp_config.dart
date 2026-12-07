import '../api/api_config.dart';

/// Réglages techniques du client STOMP.
///
/// Ce sont des valeurs de configuration de l'application (reconnexion,
/// battements de cœur, plafond de refus), pas des règles métier : le contrat
/// (`docs/api/websocket.md`, sections 1 et 5) les laisse aux applications sans
/// en fixer la valeur. Elles peuvent changer sans toucher au comportement
/// décrit par le contrat.
class StompConfig {
  /// Crée une configuration ; les valeurs par défaut sont celles de l'app.
  const StompConfig({
    this.host = 'fidju',
    this.heartbeatOutgoing = const Duration(seconds: 10),
    this.heartbeatIncoming = const Duration(seconds: 10),
    this.heartbeatTolerance = 2,
    this.connectTimeout = const Duration(seconds: 10),
    this.initialRetryDelay = const Duration(seconds: 1),
    this.maxRetryDelay = const Duration(seconds: 30),
    this.retryJitter = 0.5,
    this.maxConsecutiveRefusals = 3,
    this.dedupeCapacity = 256,
    this.stableConnection = const Duration(seconds: 30),
    this.maxFrameLength = 1 << 20,
  });

  /// En-tête `host` de `CONNECT` (valeur de l'exemple du contrat).
  final String host;

  /// Intervalle de battement que le client propose d'envoyer (`0` : aucun).
  final Duration heartbeatOutgoing;

  /// Intervalle de battement que le client souhaite recevoir (`0` : aucun).
  final Duration heartbeatIncoming;

  /// Multiple de l'intervalle de réception au-delà duquel le silence du
  /// serveur vaut perte de connexion.
  final int heartbeatTolerance;

  /// Délai laissé au serveur pour répondre `CONNECTED`.
  final Duration connectTimeout;

  /// Délai avant la première nouvelle tentative ; il double à chaque échec.
  final Duration initialRetryDelay;

  /// Plafond du délai entre deux tentatives.
  final Duration maxRetryDelay;

  /// Part aléatoire du délai, entre 0 (aucune) et 1 : le délai réel est tiré
  /// entre `délai × (1 − part)` et `délai`.
  final double retryJitter;

  /// Nombre de refus `FORBIDDEN` consécutifs après lesquels le client cesse de
  /// se reconnecter (section 5, étape 8 : « nombre plafonné de refus
  /// consécutifs », valeur de configuration des applications).
  final int maxConsecutiveRefusals;

  /// Nombre d'identifiants de messages gardés pour écarter les doublons.
  final int dedupeCapacity;

  /// Durée pendant laquelle une session doit rester ouverte avant que le délai
  /// de reconnexion reparte de zéro : un refus qui suit chaque `CONNECTED`
  /// garde ainsi le délai croissant.
  final Duration stableConnection;

  /// Taille maximale (en caractères) du texte reçu en attente d'une trame
  /// complète ; au-delà, la connexion est fermée puis rétablie.
  final int maxFrameLength;
}

/// Adresse du point de connexion STOMP, dérivée de l'adresse de l'API :
/// `https://<hôte>` donne `wss://<hôte>/ws`, et `http://<hôte local>` (mode
/// debug seulement) donne `ws://<hôte local>/ws`.
///
/// Lève une [ApiConfigException] si l'adresse de l'API n'autorise pas l'envoi
/// d'un jeton (même règle que pour les requêtes REST : jamais de jeton en clair).
Uri stompUrlFor(ApiConfig config) {
  if (!config.allowsCredentials) {
    throw const ApiConfigException('Adresse du WebSocket non sécurisée.');
  }
  return Uri(
    scheme: config.baseUrl.scheme == 'https' ? 'wss' : 'ws',
    host: config.baseUrl.host,
    port: config.baseUrl.hasPort ? config.baseUrl.port : null,
    path: '/ws',
  );
}
