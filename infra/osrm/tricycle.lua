-- Profil OSRM « tricycle » de FIDJU.
--
-- Les tricycles de FIDJU sont des véhicules à moteur : ils suivent les sens uniques et les
-- interdictions faites aux véhicules à moteur, n'empruntent ni trottoirs, ni sentiers, ni pistes
-- cyclables. Le profil voiture livré avec OSRM (car.lua) a déjà ces règles ; ce profil le reprend
-- tel quel et n'en change que ce qui distingue un tricycle d'une voiture :
--
-- 1. Vitesse plafonnée à 40 km/h sur toutes les voies, y compris quand une limitation plus haute
--    est indiquée dans OpenStreetMap : un tricycle chargé ne roule pas comme une voiture sur les
--    axes principaux, et les temps d'arrivée servent au dispatch.
-- 2. Pistes (highway=track) autorisées à 15 km/h : une partie des rues des quartiers de
--    Ziguinchor peut être cartographiée ainsi, et les tricycles y passent (couverture OSM vérifiée
--    par la story L0-06).
-- 3. Gabarit d'un tricycle (largeur, longueur, poids) pour les restrictions physiques des voies.
--
-- Les profils vélo et piéton ne conviennent pas : ils ignorent les sens uniques pour véhicules à
-- moteur et passent par des voies interdites aux tricycles.
--
-- Toute modification de ce fichier relance la préparation des données au démarrage suivant
-- (empreinte contrôlée par prepare.sh).

api_version = 4

-- Les profils fournis par l'image OSRM sont dans /opt (car.lua et lib/).
package.path = '/opt/?.lua;' .. package.path
local car = require('car')

local MAX_SPEED_KMH = 40
local TRACK_SPEED_KMH = 15

local function setup()
  local profile = car.setup()

  profile.vehicle_width = 1.5   -- mètres
  profile.vehicle_length = 3.0  -- mètres
  profile.vehicle_height = 2.0  -- mètres
  profile.vehicle_weight = 800  -- kilogrammes, en charge

  profile.speeds.highway.track = TRACK_SPEED_KMH
  for highway, speed in pairs(profile.speeds.highway) do
    profile.speeds.highway[highway] = math.min(speed, MAX_SPEED_KMH)
  end

  profile.properties.max_speed_for_map_matching = 60 / 3.6  -- m/s
  profile.tricycle_max_speed = MAX_SPEED_KMH

  return profile
end

-- Plafonne la vitesse d'un sens de circulation. Le débit (rate, en m/s) que car.lua calcule pour le
-- poids « routability » est proportionnel à la vitesse : il est réduit dans le même rapport, pour
-- que le choix d'itinéraire et la durée annoncée restent cohérents.
local function cap(result, speed_key, rate_key, max_speed)
  local speed = result[speed_key]
  if speed > max_speed then
    local rate = result[rate_key]
    if rate > 0 then
      result[rate_key] = rate * max_speed / speed
    end
    result[speed_key] = max_speed
  end
end

local function process_way(profile, way, result, relations)
  car.process_way(profile, way, result, relations)
  cap(result, 'forward_speed', 'forward_rate', profile.tricycle_max_speed)
  cap(result, 'backward_speed', 'backward_rate', profile.tricycle_max_speed)
end

return {
  setup = setup,
  process_way = process_way,
  process_node = car.process_node,
  process_turn = car.process_turn
}
