import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

/// Galerie de revue uniquement : aucune route ni page de production.
enum GallerySection { actions, fields, states, logos, typography }

class ComponentGallery extends StatelessWidget {
  const ComponentGallery({super.key, required this.section});
  final GallerySection section;

  @override
  Widget build(BuildContext context) {
    final TextTheme type = FidjuTypography.of(context);
    final List<Widget> items = switch (section) {
      GallerySection.actions => [
        FidjuButton(label: 'Commander un trajet', icon: Icons.local_taxi_outlined, onPressed: () {}),
        FidjuButton(label: 'Choisir un autre repère', variant: FidjuButtonVariant.secondary, onPressed: () {}),
        FidjuButton(label: 'Calculer le montant', variant: FidjuButtonVariant.dark, onPressed: () {}),
        FidjuButton(label: 'Envoyer une alerte', icon: Icons.warning_amber_outlined, variant: FidjuButtonVariant.danger, onPressed: () {}),
        FidjuButton(label: 'Modifier le départ', variant: FidjuButtonVariant.link, onPressed: () {}),
        const FidjuButton(label: 'Continuer', onPressed: null, disabledReason: 'Choisissez un repère pour continuer.'),
      ],
      GallerySection.fields => [
        const FidjuTextField(label: 'Repère de départ', icon: Icons.place_outlined, hintText: 'Choisissez un lieu connu'),
        const FidjuTextField(label: 'Repère de destination', icon: Icons.search, hintText: 'Rechercher un autre lieu', errorText: 'Ce repère est introuvable. Choisissez un autre lieu.'),
      ],
      GallerySection.states => [
        const OfflineBanner(message: 'Hors connexion. Vos actions seront envoyées au retour du réseau.'),
        const StatusBanner(variant: StatusBannerVariant.success, message: 'Votre demande a été enregistrée.'),
        const StatusBanner(variant: StatusBannerVariant.warning, message: 'La recherche prend plus de temps que prévu.'),
        const StatusBanner(variant: StatusBannerVariant.error, message: 'La demande a échoué. Réessayez.'),
        const LoadingState(message: 'Recherche en cours…'),
      ],
      GallerySection.logos => [
        for (final Color color in [FidjuColors.white, FidjuColors.yellow, FidjuColors.black])
          Container(
            color: color,
            padding: const EdgeInsets.all(12),
            child: const Column(mainAxisSize: MainAxisSize.min, children: [
              FidjuLogo(variant: FidjuLogoVariant.complete, semanticLabel: 'FIDJU. Petit prix, grand confort\u00a0!'),
              SizedBox(height: 8),
              Row(mainAxisAlignment: MainAxisAlignment.center, children: [
                FidjuLogo(semanticLabel: 'FIDJU'),
                SizedBox(width: 16),
                FidjuLogo(variant: FidjuLogoVariant.icon, semanticLabel: 'FIDJU'),
              ]),
            ]),
          ),
      ],
      GallerySection.typography => [
        Text('1\u00a0900\u00a0FCFA', style: type.displayLarge),
        Text('Votre trajet', style: type.headlineLarge),
        Text('Votre chauffeur arrive', style: type.titleLarge),
        Text('Confirmer le départ', style: type.labelLarge),
        Text('Le repère aide votre chauffeur à vous retrouver.', style: type.bodyLarge),
        Text('Le prix est connu avant le départ.', style: type.bodyMedium),
        Text('Informations complémentaires', style: type.bodySmall),
        for (final FontWeight weight in [FontWeight.w400, FontWeight.w500, FontWeight.w600, FontWeight.w700, FontWeight.w800])
          Text('Outfit ${weight.value} · ë ñ à é ó', style: type.bodyLarge!.copyWith(fontWeight: weight)),
      ],
    };
    final String title = switch (section) {
      GallerySection.actions => 'Actions',
      GallerySection.fields => 'Champs et erreurs',
      GallerySection.states => 'Réseau et états',
      GallerySection.logos => 'Logo officiel',
      GallerySection.typography => 'Typographie',
    };
    return SingleChildScrollView(
      padding: EdgeInsets.all(FidjuMetrics.isTablet(context) ? 24 : 20),
      child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        Text(title, style: type.headlineLarge),
        const SizedBox(height: 16),
        for (final Widget item in items) ...[item, const SizedBox(height: 8)],
      ]),
    );
  }
}
