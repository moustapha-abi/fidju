import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:url_launcher/url_launcher.dart';

/// Politique de confidentialité publiée sur le site (registre des traitements, T1).
final Uri privacyPolicyUri = Uri.parse('https://fidju.sn/confidentialite');

/// Ouvre une adresse dans le navigateur du système, hors de l'app. Remplacé dans
/// les tests : aucune page ne s'ouvre alors.
final Provider<Future<bool> Function(Uri)> privacyLinkOpenerProvider =
    Provider<Future<bool> Function(Uri)>(
      (Ref ref) =>
          (Uri uri) => launchUrl(uri, mode: LaunchMode.externalApplication),
    );
