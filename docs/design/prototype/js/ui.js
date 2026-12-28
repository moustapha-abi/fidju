/* FIDJU — prototype L0-05 : éléments d'interface partagés par les écrans. */
(function () {
  var ui = {};

  ui.fcfa = function (n) {
    return n.toLocaleString('fr-FR').replace(/[\s\u202f\u00a0]/g, '\u00a0') + '\u00a0FCFA';
  };
  ui.esc = function (s) {
    return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  };
  /* Montant dû : prix annoncé moins la réduction éventuelle (ADR 0007, ADR 0013) */
  ui.prix = function (d) { return 500; };
  ui.reduction = function (d) { return d.promo ? 100 : 0; };
  ui.du = function (d) { return ui.prix(d) - ui.reduction(d); };

  /* Totaux du service en cours, calculés à partir de ses courses (d.service).
     Montant attendu de la remise (ADR 0012) : somme des courses du service payées en espèces,
     chacune à son montant dû (prix annoncé moins la réduction). Le déclaré est la somme
     des montants confirmés par le chauffeur à chaque encaissement.
     ADR 0081, décision 4 : pour une course payée en deux parts (mode « mixte »), seule la part espèces entre dans
     l'attendu et dans le déclaré ; la part Wave, et la course payée entièrement par Wave par le QR fixe
     (mode « waveqr », déclarée par le chauffeur), sont comptées à part (waveDecl, nbWaveDecl, nbMixte). */
  ui.totaux = function (d) {
    var t = { courses: 0, helees: 0, nbEspeces: 0, attendu: 0, declare: 0, wave: 0, nonPayees: 0, especes: [], impayees: [], waveDecl: 0, nbWaveDecl: 0, nbMixte: 0 };
    (d.service || []).forEach(function (r) {
      t.courses++;
      if (r.origine === 'helee') t.helees++;
      if (r.statut === 'PAYEE' && r.mode === 'especes') {
        t.nbEspeces++; t.attendu += r.du; t.declare += (r.recu != null ? r.recu : r.du); t.especes.push(r);
      } else if (r.statut === 'PAYEE' && r.mode === 'mixte') {
        /* Copie de la course réduite à sa part espèces : les tableaux de remise lisent du et recu */
        var esp = {}; for (var k in r) esp[k] = r[k]; esp.du = r.du - r.partWave;
        t.nbEspeces++; t.nbMixte++; t.attendu += esp.du; t.declare += (r.recu != null ? r.recu : esp.du); t.especes.push(esp);
        t.waveDecl += r.partWave; t.nbWaveDecl++;
      } else if (r.statut === 'PAYEE' && r.mode === 'waveqr') {
        t.waveDecl += r.du; t.nbWaveDecl++;
      } else if (r.statut === 'PAYEE') t.wave++;
      else { t.nonPayees++; t.impayees.push(r); }
    });
    return t;
  };
  ui.course = function (d, id) {
    return (d.service || []).filter(function (r) { return r.id === id; })[0] || null;
  };

  function batterie(clair) {
    var c = clair ? '#FFFFFF' : '#141414';
    return '<svg width="26" height="13" viewBox="0 0 26 13" aria-hidden="true"><rect x="0.75" y="0.75" width="21.5" height="11.5" rx="3" fill="none" stroke="' + c + '" stroke-opacity=".45" stroke-width="1.5"/><rect x="2.5" y="2.5" width="15" height="8" rx="1.6" fill="' + c + '"/><rect x="23.5" y="4" width="2" height="5" rx="1" fill="' + c + '" fill-opacity=".45"/></svg>';
  }
  function signal(clair, actif) {
    var c = clair ? '#FFFFFF' : '#141414';
    var s = '<svg width="18" height="12" viewBox="0 0 18 12" aria-hidden="true">';
    for (var i = 0; i < 4; i++) {
      s += '<rect x="' + (i * 4.6) + '" y="' + (9 - i * 3) + '" width="3.2" height="' + (3 + i * 3) + '" rx="1" fill="' + c + '" fill-opacity="' + (actif || i === 0 ? 1 : 0.25) + '"/>';
    }
    return s + '</svg>';
  }

  /* Barre d'état du téléphone (superposée en haut de l'écran) */
  ui.barreTel = function (c, clair) {
    return '<div class="barre-tel' + (clair === 'carte' ? ' sur-carte' : (clair ? ' clair' : '')) + '"><span class="heure">' + (c.heure || '10:24') + '</span><span class="encoche"></span><span class="ind">' +
      signal(clair === true, c.online) + (c.online ? '<b class="reseau-txt">4G</b>' : '<b class="reseau-txt">—</b>') + batterie(clair === true) + '</span></div>';
  };
  /* Barre d'état du téléphone Android du chauffeur (portrait 360 × 800) : heure à gauche, caméra au centre */
  ui.barreChf = function (c) {
    return '<div class="barre-chf"><span>' + (c.heure || '07:02') + '</span><span class="camera"></span><span class="ind">' + signal(true, c.online) +
      (c.online ? '<b>4G</b>' : '<b>' + c.t('commun.sansReseau') + '</b>') + batterie(true) + '</span></div>';
  };

  /* Bandeau d'état hors ligne (noir, texte blanc, icône jaune) */
  ui.horsLigne = function (c, cle, vars) {
    if (c.online) return '';
    return '<div class="bandeau-hl" role="status">' + ic('horsreseau', 22) + '<span>' + c.t(cle || 'commun.horsLigne', vars) + '</span></div>';
  };

  ui.nav = function (c, actif, liens) {
    var items = [['accueil', 'p.nav.accueil'], ['courses', 'p.nav.courses'], ['portefeuille', 'p.nav.paiement'], ['compte', 'p.nav.compte']];
    return '<nav class="nav-tel">' + items.map(function (it) {
      return '<button type="button" class="' + (it[0] === actif ? 'on' : '') + '"' + (liens && liens[it[0]] ? ' data-go="' + liens[it[0]] + '"' : ' data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '"') + (it[0] === actif ? ' aria-current="page"' : '') + '>' +
        '<span class="nav-ic">' + ic(it[0], 24) + '</span><span>' + c.t(it[1]) + '</span></button>';
    }).join('') + '</nav>';
  };

  ui.spinner = function (taille, sombre) {
    return '<span class="spinner' + (sombre ? ' sombre' : '') + '" style="width:' + taille + 'px;height:' + taille + 'px" aria-hidden="true"></span>';
  };

  /* Libellé d'une note, lu par le lecteur d'écran et écrit à l'écran : « 1 étoile sur 5 », « 4 étoiles sur 5 » */
  ui.noteLib = function (c, n) { return n === 1 ? c.t('p.note.etoile1') : c.t('p.note.etoiles', { n: n }); };

  /* Cinq étoiles de 56 dp (composant « note », charte section 4). Groupe de boutons radio nommé par le titre qui précède (labelledby) ;
     chaque étoile dit sa valeur (« 4 étoiles sur 5 »). Les étoiles jusqu'à la note choisie sont pleines (jaune, contour noir), les autres
     vides (contour gris foncé) : la valeur ne repose pas sur la couleur seule. Verrouillées pendant l'envoi. */
  ui.etoiles = function (c, n, act, opt) {
    opt = opt || {};
    var s = '<div class="etoiles"' + (opt.titre ? ' role="radiogroup" aria-labelledby="' + opt.titre + '"' : ' role="radiogroup"') + '>';
    for (var i = 1; i <= 5; i++) {
      s += '<button type="button" role="radio" aria-checked="' + (i === n) + '" aria-label="' + ui.esc(ui.noteLib(c, i)) + '" class="' + (i <= n ? 'on' : '') + '" data-act="' + act + '" data-v="' + i + '"' + (opt.verrou ? ' disabled' : '') + '>' +
        ic('etoile', 36) + '</button>';
    }
    return s + '</div>';
  };

  /* Écart de l'exemple « Le montant reçu est différent » : 100 FCFA, borné au montant à encaisser (jamais de reçu négatif) */
  ui.ecartExemple = function (aEncaisser) { return Math.max(0, Math.min(100, aEncaisser)); };
  /* Indice de défilement (composant de l'app : _HintedScroll) : dégradé de 24 dp aux couleurs du fond et flèche vers le bas, au pied d'une
     zone qui défile. Visible seulement tant qu'il reste du contenu en dessous ; ne reçoit aucun toucher et n'est pas lu (décoratif). */
  ui.indices = function (racine) {
    racine.querySelectorAll('[data-defile]').forEach(function (z) {
      var ind = z.parentNode.querySelector('.indice-defile');
      if (!ind) return;
      var maj = function () { ind.hidden = !(z.scrollTop < z.scrollHeight - z.clientHeight - 1); };
      z.addEventListener('scroll', maj);
      if (window.ResizeObserver) {
        var ro = new ResizeObserver(maj);
        ro.observe(z);
        Array.prototype.forEach.call(z.children, function (f) { ro.observe(f); });
      }
      maj();
    });
  };
  window.ui = ui;
})();
