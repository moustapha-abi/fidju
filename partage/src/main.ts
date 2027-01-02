import { demarrer } from './page.js';

const cible = document.getElementById('contenu');
const annonces = document.getElementById('annonces');
if (cible && annonces) demarrer({ cible, annonces, fenetre: window });
