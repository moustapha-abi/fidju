import 'package:maplibre/maplibre.dart';

/// Dit si la carte doit céder la place à un message, d'après les seuls signaux du moteur.
/// Aucun texte d'erreur de la plateforme n'est lu : il peut citer des adresses.
class RideMapHealth {
  bool _tileLoaded = false;
  bool _tileFailed = false;

  /// Erreur du moteur : vrai si la carte ne peut pas s'afficher (style, source, rendu).
  /// Un caractère ou un pictogramme manquant laisse la carte en place.
  bool onError(MapErrorKind kind) => switch (kind) {
    MapErrorKind.style || MapErrorKind.source || MapErrorKind.render => true,
    MapErrorKind.glyphs || MapErrorKind.sprite || MapErrorKind.other => false,
  };

  /// Étape de chargement d'une tuile.
  void onTile(MapTileOperation operation) {
    switch (operation) {
      case MapTileOperation.loadFromNetwork ||
          MapTileOperation.loadFromCache ||
          MapTileOperation.endParse:
        _tileLoaded = true;
      case MapTileOperation.error:
        _tileFailed = true;
      case MapTileOperation.requestedFromCache ||
          MapTileOperation.requestedFromNetwork ||
          MapTileOperation.startParse ||
          MapTileOperation.cancelled:
        break;
    }
  }

  /// La carte a fini de charger : vrai si des tuiles ont échoué et qu'aucune n'est affichée
  /// (réseau coupé sans fond gardé).
  bool onIdle() => _tileFailed && !_tileLoaded;
}
