/* Script de la page de connexion FIDJU (issue #294), servi par Keycloak avec le thème : aucun script
   en ligne, aucune ressource externe, aucun appel réseau, rien n'est lu dans les champs. Fait deux choses :
   1. bouton « Afficher » du mot de passe (ADR 0059) : masqué à chaque chargement ; se masque de nouveau
      seul après 4 secondes (« 5 secondes au plus »), à la sortie du champ, à l'envoi et quand la page
      passe à l'arrière-plan ;
   2. état « trop d'essais » : après 5 échecs de suite sur la page, les champs et les boutons sont
      désactivés 3 minutes et le texte « Trop d'essais » s'affiche. Ce comptage ne dépend d'aucun compte :
      il est le même pour un matricule inconnu et pour un matricule existant, donc il ne révèle jamais
      qu'un matricule existe. Il n'est qu'un frein d'affichage : le blocage réel est celui de Keycloak
      (royaume), qui répond par le même message neutre. */
(function () {
  'use strict';

  var DELAI_MASQUAGE_MS = 4000;
  var CLE_ESSAIS = 'fidju.connexion.essais';

  /* ---- Bouton « Afficher » ---- */
  function initialiserAfficher(bouton) {
    var champ = document.getElementById(bouton.getAttribute('aria-controls'));
    if (!champ) { return; }
    var minuteur = null;

    function montrerLibelle(visible) {
      bouton.textContent = bouton.getAttribute(visible ? 'data-fj-libelle-masquer' : 'data-fj-libelle-afficher');
      bouton.setAttribute('aria-label', bouton.getAttribute(visible ? 'data-fj-aria-masquer' : 'data-fj-aria-afficher'));
      bouton.setAttribute('aria-pressed', visible ? 'true' : 'false');
    }
    function masquer() {
      if (minuteur !== null) { clearTimeout(minuteur); minuteur = null; }
      if (champ.type !== 'password') { champ.type = 'password'; }
      montrerLibelle(false);
    }
    function afficher() {
      champ.type = 'text';
      montrerLibelle(true);
      if (minuteur !== null) { clearTimeout(minuteur); }
      minuteur = setTimeout(masquer, DELAI_MASQUAGE_MS);
    }

    bouton.addEventListener('click', function () {
      if (bouton.disabled) { return; }
      if (champ.type === 'password') { afficher(); } else { masquer(); }
    });
    /* Toucher le bouton ne fait pas sortir du champ : sinon la sortie du champ remasquerait avant le clic. */
    ['pointerdown', 'mousedown'].forEach(function (nom) {
      bouton.addEventListener(nom, function (evenement) { evenement.preventDefault(); });
    });
    champ.addEventListener('blur', function (evenement) {
      if (evenement.relatedTarget !== bouton) { masquer(); }
    });
    bouton.addEventListener('blur', function (evenement) {
      if (evenement.relatedTarget !== champ) { masquer(); }
    });
    if (champ.form) { champ.form.addEventListener('submit', masquer); }
    document.addEventListener('visibilitychange', function () { if (document.hidden) { masquer(); } });
    window.addEventListener('pagehide', masquer);
    window.addEventListener('pageshow', masquer);
    masquer();
  }

  /* ---- État « trop d'essais » ---- */
  function lireEtat() {
    try {
      var brut = window.sessionStorage.getItem(CLE_ESSAIS);
      var etat = brut ? JSON.parse(brut) : null;
      if (etat && typeof etat.n === 'number' && typeof etat.jusqua === 'number') { return etat; }
    } catch (erreur) { /* stockage indisponible : pas de comptage */ }
    return { n: 0, jusqua: 0 };
  }
  function ecrireEtat(etat) {
    try { window.sessionStorage.setItem(CLE_ESSAIS, JSON.stringify(etat)); } catch (erreur) { /* sans effet */ }
  }

  function initialiserEssais(formulaire) {
    var max = parseInt(formulaire.getAttribute('data-fj-essais-max'), 10);
    var attente = parseInt(formulaire.getAttribute('data-fj-attente'), 10) * 1000;
    if (!(max > 0) || !(attente > 0)) { return; }
    var echec = formulaire.getAttribute('data-fj-echec') === 'true';
    var message = document.getElementById('fj-trop-essais');
    var messageEchec = document.getElementById('fj-echec');
    var commandes = formulaire.querySelectorAll('input:not([type="hidden"]), button');
    var etat = lireEtat();
    var maintenant = Date.now();

    function bloquer(jusqua) {
      formulaire.classList.add('fj-bloque');
      Array.prototype.forEach.call(commandes, function (commande) { commande.disabled = true; });
      if (messageEchec) { messageEchec.hidden = true; }
      if (message) { message.hidden = false; }
      setTimeout(debloquer, Math.max(0, jusqua - Date.now()));
    }
    function debloquer() {
      formulaire.classList.remove('fj-bloque');
      Array.prototype.forEach.call(commandes, function (commande) { commande.disabled = false; });
      if (message) { message.hidden = true; }
      ecrireEtat({ n: 0, jusqua: 0 });
    }

    if (etat.jusqua > maintenant) { bloquer(etat.jusqua); return; }
    if (echec) {
      etat.n += 1;
      if (etat.n >= max) {
        etat = { n: 0, jusqua: maintenant + attente };
        ecrireEtat(etat);
        bloquer(etat.jusqua);
        return;
      }
    } else {
      etat.n = 0;
    }
    etat.jusqua = 0;
    ecrireEtat(etat);
  }

  function demarrer() {
    Array.prototype.forEach.call(document.querySelectorAll('[data-fj-afficher]'), initialiserAfficher);
    var formulaire = document.getElementById('kc-form-login');
    if (formulaire) { initialiserEssais(formulaire); }
  }
  if (document.readyState === 'loading') { document.addEventListener('DOMContentLoaded', demarrer); } else { demarrer(); }
}());
