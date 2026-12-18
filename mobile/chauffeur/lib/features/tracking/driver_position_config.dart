/// Réglage de compilation des positions du chauffeur (L1-TRK-01, L1-RID-03, ADR 0087).
///
/// Une seule valeur, fournie par `--dart-define` : l'intervalle, en secondes, de relecture de
/// la configuration d'envoi des positions. **Absente, vide, illisible, nulle ou négative : les
/// positions sont éteintes**, c'est le comportement par défaut de toutes les compilations
/// (aucune position demandée, mesurée, gardée ni envoyée, aucune demande d'autorisation, y
/// compris pour la course hélée). Valide : les positions sont allumées.
///
/// Aucune durée n'est écrite ici : la valeur vient de la compilation. L'allumer en recette
/// demande l'option A de C34 ou une décision écrite du titulaire (ADR 0087).
class DriverPositionConfig {
  const DriverPositionConfig._(this.configRefreshInterval);

  /// Nom du réglage de compilation.
  static const String settingName = 'FIDJU_DRIVER_POSITION_CONFIG_REFRESH_SECONDS';

  /// Valeur fournie à la compilation (`--dart-define`), lue telle quelle.
  static const String buildConfigRefreshSeconds = String.fromEnvironment(settingName);

  /// Positions éteintes.
  static const DriverPositionConfig off = DriverPositionConfig._(null);

  /// Plus grand nombre de secondes admis : celui dont la conversion en microsecondes reste
  /// exacte sur toutes les plateformes (borne technique, pas une règle métier). Au-delà, le
  /// réglage est illisible.
  static const int _maxSeconds = 9007199254;

  static final RegExp _digits = RegExp(r'^[0-9]+$');

  /// Lit la valeur fournie à la compilation. À appeler dans `main()`.
  factory DriverPositionConfig.fromEnvironment() => DriverPositionConfig.parse(buildConfigRefreshSeconds);

  /// Lit [raw] : des chiffres décimaux seuls (aucun signe, point, exposant ni préfixe),
  /// strictement positifs. Tout le reste éteint les positions ; ne lève jamais.
  factory DriverPositionConfig.parse(String? raw) {
    final String text = (raw ?? '').trim();
    if (!_digits.hasMatch(text)) return off;
    final int? seconds = int.tryParse(text);
    if (seconds == null || seconds <= 0 || seconds > _maxSeconds) return off;
    return DriverPositionConfig._(Duration(seconds: seconds));
  }

  /// Intervalle de relecture de la configuration d'envoi ; `null` : positions éteintes.
  final Duration? configRefreshInterval;

  /// Vrai si les positions sont allumées.
  bool get enabled => configRefreshInterval != null;

  @override
  String toString() => 'DriverPositionConfig(enabled: $enabled)';
}
