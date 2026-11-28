/** Libellé du bouton proposé après un refus 403 (`common.backHome`). */
export const BACK_HOME_LABEL = "Retour à l'accueil";

/** Après un refus 403 : un seul lien « Retour à l'accueil », qui mène à la flotte en direct. */
export function expectBackHome(container: ParentNode): void {
  const links = container.querySelectorAll<HTMLAnchorElement>('[data-testid="back-home"]');
  expect(links).toHaveLength(1);
  expect(links[0].textContent?.trim()).toBe(BACK_HOME_LABEL);
  expect(links[0].getAttribute('href')).toBe('/flotte');
}

/** Hors refus 403 (401, erreur du serveur, chargement) : aucun lien « Retour à l'accueil ». */
export function expectNoBackHome(container: ParentNode): void {
  expect(container.querySelector('[data-testid="back-home"]')).toBeNull();
}
