/* FIDJU — prototype L0-05 : plan schématique de Ziguinchor (SVG, sans tuile externe).
   Repère monde : 1000 × 1000. Le plan n'est pas à l'échelle ; les quartiers et repères
   sont placés de façon indicative pour le prototype. */
(function () {
  var W = {
    // Points utiles (coordonnées monde)
    moi: [470, 487],
    marche: [610, 382],
    gare: [792, 690],
    hopital: [420, 250],
    maison: [302, 612],
    port: [505, 178],
    pont: [872, 140],
    lyndiane: [560, 760]
  };

  var routesPrincipales = [
    [[40, 560], [200, 520], [380, 500], [470, 487], [560, 470], [700, 455], [760, 450], [980, 430]],
    [[520, 178], [530, 300], [540, 390], [545, 470], [560, 640], [600, 820], [640, 995]],
    [[530, 300], [700, 250], [830, 190], [872, 140], [905, 60], [930, 0]],
    [[545, 470], [420, 640], [320, 800], [240, 995]],
    [[560, 640], [700, 660], [792, 690], [990, 760]]
  ];
  var routesSecondaires = [
    [[230, 232], [420, 238], [520, 242]],
    [[300, 236], [320, 400], [340, 560]],
    [[150, 385], [320, 400], [540, 390], [610, 382], [740, 362], [850, 330], [930, 300]],
    [[650, 290], [680, 470], [700, 660]],
    [[760, 450], [800, 560], [820, 700]],
    [[200, 520], [302, 612], [420, 640], [560, 640]],
    [[302, 612], [260, 780]],
    [[420, 745], [560, 760], [760, 800], [900, 840]],
    [[380, 500], [400, 330], [420, 250]],
    [[610, 382], [620, 300]],
    [[850, 330], [880, 520], [900, 700]],
    [[110, 700], [302, 612]],
    [[700, 455], [720, 560], [700, 660]],
    [[470, 487], [480, 560], [420, 640]]
  ];

  var trajets = {
    moiMarche: [[470, 487], [545, 470], [540, 390], [610, 382]],
    moiGare: [[470, 487], [545, 470], [560, 640], [700, 660], [792, 690]],
    moiHopital: [[470, 487], [380, 500], [400, 330], [420, 250]],
    moiMaison: [[470, 487], [480, 560], [420, 640], [302, 612]],
    approche: [[700, 455], [560, 470], [470, 487]],
    gareHopital: [[792, 690], [700, 660], [560, 640], [545, 470], [540, 390], [530, 300], [520, 242], [420, 238], [420, 250]],
    approcheGare: [[700, 455], [720, 560], [700, 660], [792, 690]],
    helee: [[560, 640], [560, 700], [560, 760]],
    heleeFin: [[560, 640], [560, 700], [560, 760], [420, 745]],
    horsService: [[302, 330], [320, 400], [330, 480], [340, 560]],
    alerte: [[545, 470], [500, 535], [470, 580]]
  };

  var quartiers = [
    ['ESCALE', 600, 225], ['BOUDODY', 300, 200], ['SANTHIABA', 250, 330], ['BOUCOTTE', 420, 440],
    ['TILÈNE', 780, 400], ['KANDÉ', 870, 610], ['NÉMA', 200, 640], ['LYNDIANE', 470, 820], ['GOUMEL', 740, 880],
    ['COLOBANE', 690, 320]
  ];

  var reperesDef = {
    marche: { p: W.marche, nom: 'Marché Saint-Maur', ic: 'marche' },
    gare: { p: W.gare, nom: 'Gare routière', ic: 'gare' },
    hopital: { p: W.hopital, nom: 'Hôpital régional', ic: 'hopital' },
    port: { p: W.port, nom: 'Port', ic: 'drapeau' },
    pont: { p: W.pont, nom: 'Pont Émile Badiane', ic: 'drapeau' }
  };

  function pts(a) { return a.map(function (p) { return p[0] + ',' + p[1]; }).join(' '); }
  function esc(s) { return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;'); }

  /* Icône (24×24) placée et mise à l'échelle k dans le repère monde */
  function icone(nom, x, y, taille, k, couleur) {
    var s = (taille * k) / 24;
    var svg = window.ic(nom, 24).replace(/^<svg[^>]*>/, '').replace(/<\/svg>$/, '');
    return '<g transform="translate(' + (x - taille * k / 2) + ',' + (y - taille * k / 2) + ') scale(' + s + ')" fill="none" stroke="' +
      (couleur || '#141414') + '" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">' + svg + '</g>';
  }

  function etiquette(x, y, texte, k, opts) {
    opts = opts || {};
    var fs = 12 * k, padX = 8 * k, h = 24 * k, iw = opts.ic ? 16 * k : 0;
    var w = texte.length * 6.6 * k + padX * 2 + (iw ? iw + 4 * k : 0);
    var dx = opts.gauche ? -w - 14 * k : 14 * k;
    var gx = x + dx, gy = y - h / 2;
    var fond = opts.fond || '#FFFFFF', coul = opts.coul || '#141414';
    return '<g><rect x="' + gx + '" y="' + gy + '" width="' + w + '" height="' + h + '" rx="' + (h / 2) + '" fill="' + fond +
      '" stroke="rgba(20,20,20,.12)" stroke-width="' + k + '"/>' +
      (iw ? icone(opts.ic, gx + padX + iw / 2, y, 16, k, coul) : '') +
      '<text x="' + (gx + padX + (iw ? iw + 4 * k : 0)) + '" y="' + (y + fs * 0.36) + '" font-size="' + fs + '" font-weight="600" fill="' + coul + '">' + esc(texte) + '</text></g>';
  }

  function marqueurTricycle(t, k) {
    var r = (t.grand ? 19 : 16) * k;
    var fill = t.fantome ? '#C9CCC2' : '#F6C21C';
    var out = '';
    if (t.halo) out += '<circle cx="' + t.x + '" cy="' + t.y + '" r="' + r * 2.1 + '" fill="#F6C21C" opacity=".25" class="pulse"/>';
    out += '<circle cx="' + t.x + '" cy="' + (t.y + 2 * k) + '" r="' + r + '" fill="rgba(0,0,0,.18)"/>';
    out += '<circle cx="' + t.x + '" cy="' + t.y + '" r="' + r + '" fill="' + fill + '" stroke="#141414" stroke-width="' + 2.5 * k + '"/>';
    if (t.n) {
      out += '<text x="' + t.x + '" y="' + (t.y + 4.6 * k) + '" text-anchor="middle" font-size="' + 13 * k + '" font-weight="800" fill="#141414">' + esc(t.n) + '</text>';
    } else {
      out += icone('tricycle', t.x, t.y, 18, k, '#141414');
    }
    if (t.etat) {
      var c = { dispo: '#1B7A2E', course: '#141414', alerte: '#B42318', silence: '#8A8D84', hors: '#8A8D84' }[t.etat] || '#141414';
      out += '<circle cx="' + (t.x + r * 0.78) + '" cy="' + (t.y - r * 0.78) + '" r="' + 6 * k + '" fill="' + c + '" stroke="#FFFFFF" stroke-width="' + 2 * k + '"/>';
    }
    if (t.label) out += etiquette(t.x + 6 * k, t.y, t.label, k, { fond: '#141414', coul: '#FFFFFF' });
    return out;
  }

  /* carte({ w, h, vue:[x,y,vw,vh], ... }) → SVG plein cadre */
  window.carte = function (o) {
    var v = o.vue || [150, 120, 700, 820];
    var echelle = Math.max(o.w / v[2], o.h / v[3]);
    var k = 1 / echelle;
    var s = '';
    // Fond de carte, ilots bâtis et verdure
    s += '<rect x="-500" y="-500" width="2000" height="2000" fill="#EEF0E6"/>';
    s += '<path d="M120 300 L460 270 L520 420 L360 470 L170 450 Z M560 260 L760 230 L800 420 L600 420 Z M200 560 L520 520 L540 700 L260 720 Z M600 520 L860 480 L880 760 L620 740 Z" fill="#E5E8DB"/>';
    s += '<path d="M60 840 C 140 780 230 860 220 940 L 40 980 Z M 860 860 C 930 820 990 880 980 980 L 820 990 Z M 110 420 C 150 400 170 470 120 480 Z" fill="#DCE6CF"/>';
    // Fleuve Casamance (nord) et marigot (est)
    s += '<path d="M-500 -500 L1500 -500 L1500 95 C 1200 110 1000 120 880 125 C 760 132 640 160 520 165 C 380 172 250 150 120 168 C 40 178 -100 175 -500 172 Z" fill="#C5DBD8"/>';
    s += '<path d="M-500 172 C -100 175 40 178 120 168 C 250 150 380 172 520 165 C 640 160 760 132 880 125 C 1000 120 1200 110 1500 95" fill="none" stroke="#B3CDC9" stroke-width="2" vector-effect="non-scaling-stroke"/>';
    s += '<path d="M980 110 C 940 260 960 420 940 560 C 925 660 960 760 1010 820 L 1500 820 L 1500 95 Z" fill="#C5DBD8"/>';
    s += '<text x="260" y="110" font-size="' + 13 * k + '" font-weight="600" fill="#4F6F6B" letter-spacing="' + 3 * k + '" font-style="italic">FLEUVE CASAMANCE</text>';
    // Zone de service
    if (o.zone !== false) {
      s += '<path d="M90 205 L480 180 L860 178 L935 330 L940 640 L880 905 L560 960 L200 905 L60 640 Z" fill="rgba(27,122,46,.05)" stroke="#1B7A2E" stroke-width="2" stroke-dasharray="7 6" vector-effect="non-scaling-stroke"/>';
    }
    // Routes
    routesSecondaires.forEach(function (r) {
      s += '<polyline points="' + pts(r) + '" fill="none" stroke="#D3D6C9" stroke-width="8" stroke-linecap="round" stroke-linejoin="round" vector-effect="non-scaling-stroke"/>';
    });
    routesSecondaires.forEach(function (r) {
      s += '<polyline points="' + pts(r) + '" fill="none" stroke="#FFFFFF" stroke-width="5.5" stroke-linecap="round" stroke-linejoin="round" vector-effect="non-scaling-stroke"/>';
    });
    routesPrincipales.forEach(function (r) {
      s += '<polyline points="' + pts(r) + '" fill="none" stroke="#CDD0C2" stroke-width="13" stroke-linecap="round" stroke-linejoin="round" vector-effect="non-scaling-stroke"/>';
    });
    routesPrincipales.forEach(function (r) {
      s += '<polyline points="' + pts(r) + '" fill="none" stroke="#FFFFFF" stroke-width="9.5" stroke-linecap="round" stroke-linejoin="round" vector-effect="non-scaling-stroke"/>';
    });
    // Pont
    s += '<polyline points="872,140 905,60 930,0" fill="none" stroke="#9EA295" stroke-width="13" stroke-linecap="butt" vector-effect="non-scaling-stroke"/>';
    s += '<polyline points="872,140 905,60 930,0" fill="none" stroke="#FFFFFF" stroke-width="9" vector-effect="non-scaling-stroke"/>';
    // Quartiers
    if (o.quartiers !== false) {
      quartiers.forEach(function (q) {
        s += '<text x="' + q[1] + '" y="' + q[2] + '" text-anchor="middle" font-size="' + 11 * k + '" font-weight="700" fill="#6A6D64" letter-spacing="' + 1.6 * k + '">' + q[0] + '</text>';
      });
    }
    // Cercle de recherche
    if (o.cercle) {
      s += '<circle cx="' + o.cercle[0] + '" cy="' + o.cercle[1] + '" r="' + 90 * k + '" fill="rgba(246,194,28,.18)" stroke="#F6C21C" stroke-width="2" vector-effect="non-scaling-stroke" class="onde"/>';
      s += '<circle cx="' + o.cercle[0] + '" cy="' + o.cercle[1] + '" r="' + 150 * k + '" fill="none" stroke="#F6C21C" stroke-width="1.5" opacity=".6" vector-effect="non-scaling-stroke" class="onde onde2"/>';
    }
    // Trajets
    (o.trajets || []).forEach(function (tr) {
      var p = typeof tr.p === 'string' ? trajets[tr.p] : tr.p;
      var c = tr.coul || '#141414';
      s += '<polyline points="' + pts(p) + '" fill="none" stroke="#FFFFFF" stroke-width="' + ((tr.ep || 6) + 4) + '" stroke-linecap="round" stroke-linejoin="round" vector-effect="non-scaling-stroke" opacity="' + (tr.tirets ? 0 : 1) + '"/>';
      s += '<polyline points="' + pts(p) + '" fill="none" stroke="' + c + '" stroke-width="' + (tr.ep || 6) + '" stroke-linecap="round" stroke-linejoin="round" vector-effect="non-scaling-stroke"' +
        (tr.tirets ? ' stroke-dasharray="2 11"' : '') + '/>';
    });
    // Repères
    (o.reperes || []).forEach(function (id) {
      var gauche = id.slice(-1) === '<';
      var r = reperesDef[gauche ? id.slice(0, -1) : id]; if (!r) return;
      s += '<circle cx="' + r.p[0] + '" cy="' + r.p[1] + '" r="' + 5 * k + '" fill="#141414" stroke="#FFFFFF" stroke-width="' + 2 * k + '"/>';
      s += etiquette(r.p[0], r.p[1], r.nom, k, { ic: r.ic, gauche: gauche });
    });
    if (o.extra) s += o.extra(k, W);
    // Départ (épingle noire) et arrivée (épingle verte)
    function epingle(p, coul, txt) {
      var x = p[0], y = p[1], r = 13 * k;
      var g = '<path d="M' + x + ' ' + y + ' C ' + (x - r) + ' ' + (y - r * 1.4) + ' ' + (x - r * 1.35) + ' ' + (y - r * 2.6) + ' ' + x + ' ' + (y - r * 2.9) +
        ' C ' + (x + r * 1.35) + ' ' + (y - r * 2.6) + ' ' + (x + r) + ' ' + (y - r * 1.4) + ' ' + x + ' ' + y + ' Z" fill="' + coul + '" stroke="#FFFFFF" stroke-width="' + 2.5 * k + '"/>';
      g += '<circle cx="' + x + '" cy="' + (y - r * 1.95) + '" r="' + 4.5 * k + '" fill="#FFFFFF"/>';
      if (txt) g += etiquette(x + 2 * k, y - r * 1.95, txt, k, { fond: coul, coul: '#FFFFFF' });
      return g;
    }
    if (o.depart) s += epingle(o.depart.p, '#141414', o.depart.txt);
    if (o.arrivee) s += epingle(o.arrivee.p, '#1B7A2E', o.arrivee.txt);
    // Position du passager
    if (o.moi) {
      var m = o.moi.p || W.moi;
      s += '<circle cx="' + m[0] + '" cy="' + m[1] + '" r="' + 26 * k + '" fill="rgba(20,20,20,.10)"/>';
      s += '<circle cx="' + m[0] + '" cy="' + m[1] + '" r="' + 8.5 * k + '" fill="#141414" stroke="#FFFFFF" stroke-width="' + 3.5 * k + '"/>';
      if (o.moi.txt) s += etiquette(m[0], m[1], o.moi.txt, k, {});
    }
    (o.tricycles || []).forEach(function (t) { s += marqueurTricycle(t, k); });

    return '<svg class="carte" width="' + o.w + '" height="' + o.h + '" viewBox="' + v.join(' ') +
      '" preserveAspectRatio="xMidYMid slice" role="img" aria-label="Plan schématique de Ziguinchor" font-family="Outfit, Inter, system-ui, sans-serif">' + s + '</svg>';
  };
  /* Cadre centré sur (cx, cy) au zoom s (px par unité), point placé en (px, py) du conteneur */
  window.carte.centre = function (cx, cy, s, w, h, px, py) {
    return [cx - px / s, cy - py / s, w / s, h / s];
  };
  window.carte.W = W;
  window.carte.trajets = trajets;
})();
