-- L1-RID-02, partie 4a : repères locaux de Ziguinchor (issue #117, question 2 ; opération listLandmarks du contrat).
--
-- Données : © les contributeurs d'OpenStreetMap, disponibles sous licence Open Database License (ODbL) 1.0.
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici (backend/README.md). Le contenu ne
-- change que par migration : afterMigrate.sql ne laisse à fidju_app que la lecture. La version 19 est réservée par une
-- autre pull request (#183).
--
-- Contenu : les 60 repères de docs/cartographie/reperes-initiaux.csv (issue #61), liste validée telle quelle par le
-- product owner titulaire le 23 octobre 2026, reprise sans ajout, retrait ni changement de nom. Colonnes : celles du
-- schéma Landmark du contrat (id, name, neighborhood, point) et ce que recommande le rapport
-- docs/cartographie/couverture-osm-ziguinchor.md (recommandations, point 3) et que donne le CSV : catégorie, source,
-- identifiant OSM, plus l'heure de création. Ni variantes de noms ni noms en wolof : ils n'existent pas encore. La
-- colonne a_valider du CSV n'est pas reprise : la liste entière a été validée le 23 octobre 2026.
--
-- Identifiants : UUID version 7 (ADR 0015), écrits en littéraux fixes, générés une fois, croissants dans l'ordre du CSV,
-- pour que chaque environnement serve les mêmes identifiants. Point : geography(Point, 4326), construit par
-- ST_MakePoint(longitude, latitude) ; les valeurs ci-dessous gardent l'ordre du CSV (latitude, puis longitude). Heure de
-- création : celle de la migration, tronquée à la milliseconde, comme le tarif initial de V3.
--
-- Tri de listLandmarks par nom : collation ICU française « fr-x-icu » sur la colonne, pour un ordre alphabétique
-- français (« Église » parmi les E, pas après Z) qui ne dépend pas de la collation par défaut de la base.

CREATE TABLE landmarks (
    id           uuid                             NOT NULL,
    name         varchar(100) COLLATE "fr-x-icu"  NOT NULL,
    neighborhood varchar(100)                     NULL,
    category     varchar(30)                      NOT NULL,
    point        geography(Point, 4326)           NOT NULL,
    source       varchar(30)                      NOT NULL,
    osm_id       varchar(30)                      NULL,
    created_at   timestamptz                      NOT NULL,
    CONSTRAINT landmarks_pk PRIMARY KEY (id),
    CONSTRAINT landmarks_name_not_blank_ck CHECK (btrim(name) <> ''),
    CONSTRAINT landmarks_neighborhood_not_blank_ck CHECK (neighborhood IS NULL OR btrim(neighborhood) <> ''),
    -- Catégorie du CSV, en minuscules ASCII et soulignés (transport, rond_point, station_service…). La liste des
    -- catégories n'est pas figée ici : aucune source ne la fixe.
    CONSTRAINT landmarks_category_ck CHECK (category ~ '^[a-z]+(_[a-z]+)*$'),
    CONSTRAINT landmarks_source_not_blank_ck CHECK (btrim(source) <> ''),
    -- Identifiant OSM au format du CSV : type d'objet, barre oblique, numéro.
    CONSTRAINT landmarks_osm_id_ck CHECK (osm_id IS NULL OR osm_id ~ '^(node|way|relation)/[1-9][0-9]*$'),
    -- Un repère issu d'OpenStreetMap garde son identifiant OSM.
    CONSTRAINT landmarks_osm_source_ck CHECK (source <> 'OpenStreetMap' OR osm_id IS NOT NULL),
    CONSTRAINT landmarks_osm_id_uk UNIQUE (osm_id)
);

-- listLandmarks : tri par nom (collation de la colonne), puis par identifiant ; pagination par clé (nom, identifiant).
CREATE INDEX landmarks_name_id_idx ON landmarks (name, id);

COMMENT ON TABLE landmarks IS 'Repères locaux de Ziguinchor (listLandmarks) ; contenu changé par migration seulement.';
COMMENT ON COLUMN landmarks.neighborhood IS 'Quartier (colonne quartier du CSV), nul s''il est inconnu.';
COMMENT ON COLUMN landmarks.category IS 'Catégorie du repère (colonne categorie du CSV) ; pas servie par le contrat.';
COMMENT ON COLUMN landmarks.point IS 'Point WGS84 (SRID 4326) du repère.';
COMMENT ON COLUMN landmarks.source IS 'Origine du repère (OpenStreetMap pour la liste initiale).';
COMMENT ON COLUMN landmarks.osm_id IS 'Identifiant de l''objet OpenStreetMap (node/…, way/…, relation/…), nul hors OSM.';

INSERT INTO landmarks (id, name, neighborhood, category, point, source, osm_id, created_at)
SELECT v.id::uuid,
       v.name,
       v.neighborhood,
       v.category,
       ST_SetSRID(ST_MakePoint(v.lon::double precision, v.lat::double precision), 4326)::geography,
       v.source,
       v.osm_id,
       date_trunc('milliseconds', now())
FROM (VALUES
    ('01a1aa0a-d8c0-7828-ab21-e1dc89ba3289', 'Gare routière de Ziguinchor', 'Goumel', 'transport',
     12.583667, -16.261920, 'OpenStreetMap', 'way/201956120'),
    ('01a1aa0a-d8c1-7fb6-8e82-c62e64b9fcbf', 'Gare maritime de Ziguinchor (embarcadère)', 'Escale', 'transport',
     12.588188, -16.268231, 'OpenStreetMap', 'node/3792858197'),
    ('01a1aa0a-d8c2-74e3-b906-a44e0d7555d0', 'Aéroport de Ziguinchor', 'Kansahoudi', 'aeroport',
     12.556528, -16.283219, 'OpenStreetMap', 'relation/5568071'),
    ('01a1aa0a-d8c3-7bf4-85f5-4636c9d8f746', 'Garage Banjul', 'Goumel', 'transport',
     12.584031, -16.261746, 'OpenStreetMap', 'node/9066592217'),
    ('01a1aa0a-d8c4-7511-958f-2b08afd08e24', 'Gare Dakar Dem Dikk', 'Boucotte Centre', 'transport',
     12.563085, -16.277882, 'OpenStreetMap', 'node/12497804607'),
    ('01a1aa0a-d8c5-7ab3-8750-8b5a8052b0f0', 'Clandos pour Mpack', 'Tidele', 'transport',
     12.562151, -16.266262, 'OpenStreetMap', 'node/11314874569'),
    ('01a1aa0a-d8c6-76bd-b16b-2184b20aa149', 'Ancien Daral', 'Belfort', 'transport',
     12.573076, -16.265593, 'OpenStreetMap', 'node/2282313123'),
    ('01a1aa0a-d8c7-7e77-81c8-17ad0c3d4296', 'Rond-point Jean-Paul II', 'Escale', 'rond_point',
     12.583606, -16.271516, 'OpenStreetMap', 'way/201951619'),
    ('01a1aa0a-d8c8-7cfc-95a9-59bc27429df0', 'Rond-point Aline Sitoé Diatta', 'Santhiaba', 'rond_point',
     12.581655, -16.264089, 'OpenStreetMap', 'way/201918678'),
    ('01a1aa0a-d8c9-710d-98f7-b44758408b75', 'Rond-point Boucotte Sindiang', 'Boucotte Nord', 'rond_point',
     12.577528, -16.277938, 'OpenStreetMap', 'way/202837300'),
    ('01a1aa0a-d8ca-7563-82a5-62a1a59ca90a', 'Rond-point de Kandé', 'Kandé Sibe', 'rond_point',
     12.572963, -16.259411, 'OpenStreetMap', 'way/376125249'),
    ('01a1aa0a-d8cb-7bf8-89e5-3983b2b8a1c1', 'Pont Émile Badiane', 'Goumel', 'pont',
     12.589501, -16.262657, 'OpenStreetMap', 'way/26094820'),
    ('01a1aa0a-d8cc-732c-96e0-2fba6b7f94a7', 'Marché Saint-Maur', 'Boucotte Est', 'marche',
     12.574136, -16.275688, 'OpenStreetMap', 'way/202829042'),
    ('01a1aa0a-d8cd-77b2-be1d-7e608b9b1f36', 'Marché de l''Escale', 'Escale', 'marche',
     12.587418, -16.270515, 'OpenStreetMap', 'way/375959498'),
    ('01a1aa0a-d8ce-76c5-8495-60ca4f1a6715', 'Marché de Tilène', 'Tilène', 'marche',
     12.568070, -16.264653, 'OpenStreetMap', 'way/202696034'),
    ('01a1aa0a-d8cf-7085-b36f-7e7e768247f0', 'Marché de Kandé (Banéto)', 'Kandé Sibe', 'marche',
     12.571705, -16.260358, 'OpenStreetMap', 'way/218903454'),
    ('01a1aa0a-d8d0-703a-90dd-5971889417d3', 'Marché de Colobane', 'Colobane', 'marche',
     12.574867, -16.288965, 'OpenStreetMap', 'way/218988185'),
    ('01a1aa0a-d8d1-732e-be0a-a266bbaef52e', 'Marché Mancagne', 'Boucotte Est', 'marche',
     12.573309, -16.277118, 'OpenStreetMap', 'way/219030049'),
    ('01a1aa0a-d8d2-7e09-8516-6d69e2f32f83', 'Marché Maracana', 'Colobane', 'marche',
     12.572591, -16.292293, 'OpenStreetMap', 'way/219002368'),
    ('01a1aa0a-d8d3-7b89-89d5-5c63a44ad7f3', 'Marché de l''Ancien Bac', 'Boudody', 'marche',
     12.588395, -16.273649, 'OpenStreetMap', 'way/202569168'),
    ('01a1aa0a-d8d4-7b20-84d9-d8b38c6df30c', 'Hôpital régional de Ziguinchor', 'Kansahoudi', 'sante',
     12.558029, -16.282382, 'OpenStreetMap', 'way/207157394'),
    ('01a1aa0a-d8d5-7bdf-adfc-aa04ef2fad41', 'Hôpital de la Paix', 'Boucotte Est', 'sante',
     12.568842, -16.276392, 'OpenStreetMap', 'relation/5605265'),
    ('01a1aa0a-d8d6-7c30-bd46-54fc2cda9dd9', 'Dispensaire municipal Colette Senghor', 'Boucotte Ouest', 'sante',
     12.573203, -16.278813, 'OpenStreetMap', 'node/2282324029'),
    ('01a1aa0a-d8d7-76d3-9c6c-6c23e4d44295', 'Poste de santé de Kandé', 'Kandé Sibe', 'sante',
     12.575196, -16.263186, 'OpenStreetMap', 'way/218871313'),
    ('01a1aa0a-d8d8-7edb-9b35-feca5b0cc310', 'Poste de santé de Colobane', 'Colobane', 'sante',
     12.575424, -16.293201, 'OpenStreetMap', 'node/2281924235'),
    ('01a1aa0a-d8d9-7eb7-9609-4b6cb786685d', 'Poste de santé de Santhiaba Ouest', 'Santhiaba', 'sante',
     12.580412, -16.269387, 'OpenStreetMap', 'way/202518637'),
    ('01a1aa0a-d8da-7614-8c81-80eb4a7c247a', 'Poste de santé Santa Yalla', 'Soucoupapaye', 'sante',
     12.574321, -16.285661, 'OpenStreetMap', 'node/2281953640'),
    ('01a1aa0a-d8db-7933-ad7b-a82e1826c3f9', 'Pharmacie du Rond-Point', 'Escale', 'pharmacie',
     12.583167, -16.271545, 'OpenStreetMap', 'node/2125319404'),
    ('01a1aa0a-d8dc-7ba8-b2db-dfa775e7f1e0', 'Pharmacie de la Paix', 'Boucotte Centre', 'pharmacie',
     12.569716, -16.277477, 'OpenStreetMap', 'node/2974391433'),
    ('01a1aa0a-d8dd-7693-a920-fe74e12eac66', 'Pharmacie du Stade', 'Kandé Sibe', 'pharmacie',
     12.577343, -16.257362, 'OpenStreetMap', 'node/2280851237'),
    ('01a1aa0a-d8de-75ac-a056-165f1dbea686', 'Université Assane Seck de Ziguinchor', NULL, 'enseignement',
     12.550067, -16.283748, 'OpenStreetMap', 'way/218915006'),
    ('01a1aa0a-d8df-78b7-b7b8-f765267da9ff', 'Université catholique de l''Afrique de l''Ouest', 'Santhiaba', 'enseignement',
     12.583049, -16.266978, 'OpenStreetMap', 'node/2280841003'),
    ('01a1aa0a-d8e0-77c5-9259-6c8b486b80e4', 'Lycée Djignabo Bassène', 'Kansahoudi', 'enseignement',
     12.562069, -16.275360, 'OpenStreetMap', 'way/207163342'),
    ('01a1aa0a-d8e1-7889-8d25-81ebcde7c995', 'Lycée Peyrissac', 'Boucotte Ouest', 'enseignement',
     12.574910, -16.282723, 'OpenStreetMap', 'way/218988183'),
    ('01a1aa0a-d8e2-7001-8490-6163cb38ec50', 'Lycée El Hadj Omar Lamine Badji', 'Djibock', 'enseignement',
     12.562219, -16.245771, 'OpenStreetMap', 'way/295028352'),
    ('01a1aa0a-d8e3-7828-b8dc-d931aeba8c10', 'Collège Saint-Charles Lwanga', 'Cobitène', 'enseignement',
     12.578253, -16.285530, 'OpenStreetMap', 'relation/5606898'),
    ('01a1aa0a-d8e4-7ffd-8b72-3a7ea2fd0ae7', 'Alliance franco-sénégalaise', 'Boucotte Centre', 'culture',
     12.568208, -16.277541, 'OpenStreetMap', 'way/218495176'),
    ('01a1aa0a-d8e5-7511-8269-74f402724002', 'Centre culturel régional', 'Tidele', 'culture',
     12.565698, -16.267360, 'OpenStreetMap', 'way/202395408'),
    ('01a1aa0a-d8e6-702c-aa75-c469737174bb', 'Cathédrale Saint-Antoine-de-Padoue', 'Escale', 'culte',
     12.583200, -16.272264, 'OpenStreetMap', 'way/202565631'),
    ('01a1aa0a-d8e7-7c79-afab-d2ac95f27188', 'Église Saint-Benoît', 'Kansahoudi', 'culte',
     12.561166, -16.280211, 'OpenStreetMap', 'way/219023226'),
    ('01a1aa0a-d8e8-78eb-9b4e-5ae6a4512559', 'Mosquée de Santhiaba', 'Santhiaba', 'culte',
     12.581102, -16.269079, 'OpenStreetMap', 'way/202517422'),
    ('01a1aa0a-d8e9-7a77-b0fa-49ec50c764be', 'Mosquée de Boucotte Centre', 'Boucotte Centre', 'culte',
     12.565598, -16.279460, 'OpenStreetMap', 'node/2162449747'),
    ('01a1aa0a-d8ea-79bb-ac90-6d09e0b2e8a4', 'Mosquée de Grand-Dakar', 'Boucotte Sud', 'culte',
     12.561112, -16.286738, 'OpenStreetMap', 'way/202650207'),
    ('01a1aa0a-d8eb-7f90-ba5e-0a513022c0e8', 'Mosquée de Kadior', 'Boucotte Est', 'culte',
     12.570188, -16.275312, 'OpenStreetMap', 'way/218493758'),
    ('01a1aa0a-d8ec-7f05-907f-7c5fadc87d5b', 'Mairie de Ziguinchor (Escale)', 'Escale', 'administration',
     12.586398, -16.270876, 'OpenStreetMap', 'way/202567810'),
    ('01a1aa0a-d8ed-795b-8d66-92e01c8e423d', 'Mairie de Ziguinchor (Boucotte)', 'Boucotte Centre', 'administration',
     12.566234, -16.279428, 'OpenStreetMap', 'node/2162469009'),
    ('01a1aa0a-d8ee-753a-842e-b8e2bae2ce6c', 'Gouvernance', 'Boudody', 'administration',
     12.586540, -16.273512, 'OpenStreetMap', 'way/202395523'),
    ('01a1aa0a-d8ef-7956-957c-68e06cd68ae4', 'Préfecture', 'Boudody', 'administration',
     12.584984, -16.274914, 'OpenStreetMap', 'way/202395525'),
    ('01a1aa0a-d8f0-76c3-b8c1-c6bbd5f2aac1', 'La Poste', 'Escale', 'administration',
     12.586224, -16.272034, 'OpenStreetMap', 'node/2126152001'),
    ('01a1aa0a-d8f1-7f64-8de8-901f05e5961b', 'Commissariat urbain', 'Escale', 'administration',
     12.586019, -16.272895, 'OpenStreetMap', 'node/2274175277'),
    ('01a1aa0a-d8f2-749e-8dfe-a6ec72b3e851', 'Cour d''appel', 'Escale', 'administration',
     12.585096, -16.273073, 'OpenStreetMap', 'way/582879508'),
    ('01a1aa0a-d8f3-792d-b506-63fa1546d93f', 'CBAO Escale', 'Escale', 'banque',
     12.585389, -16.271080, 'OpenStreetMap', 'node/2125393587'),
    ('01a1aa0a-d8f4-7282-8406-b843c278ac84', 'Station Total du rond-point Jean-Paul II', 'Escale', 'station_service',
     12.583511, -16.271143, 'OpenStreetMap', 'node/3777350089'),
    ('01a1aa0a-d8f5-701a-9426-00ef3c326e9b', 'Station Shell de Santhiaba', 'Santhiaba', 'station_service',
     12.583840, -16.262565, 'OpenStreetMap', 'node/6792135932'),
    ('01a1aa0a-d8f6-7ed4-93ff-91a2a936a1bd', 'Hôtel Kadiandoumagne', 'Boudody', 'hotel',
     12.588484, -16.274516, 'OpenStreetMap', 'relation/5598616'),
    ('01a1aa0a-d8f7-7731-8965-05d7fde5f161', 'Hôtel Sangamar', 'Goumel', 'hotel',
     12.587919, -16.253245, 'OpenStreetMap', 'relation/5607119'),
    ('01a1aa0a-d8f8-72bb-aef1-28c20fd6cf77', 'Stade Aline Sitoé Diatta', 'Djefaye', 'stade',
     12.579965, -16.258683, 'OpenStreetMap', 'way/201952213'),
    ('01a1aa0a-d8f9-76b6-beab-c7bd431f0093', 'Stade Jules François Bocandé', 'Kansahoudi', 'stade',
     12.560226, -16.275680, 'OpenStreetMap', 'way/376196724'),
    ('01a1aa0a-d8fa-798b-970b-add2c972fd52', 'Stade municipal', 'Escale', 'stade',
     12.583826, -16.269773, 'OpenStreetMap', 'way/202557145'),
    ('01a1aa0a-d8fb-7220-b85c-a31d156211d7', 'Place des Naufragés', 'Escale', 'memorial',
     12.587851, -16.270312, 'OpenStreetMap', 'way/202680348')
) AS v (id, name, neighborhood, category, lat, lon, source, osm_id);
