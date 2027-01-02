/* Les dates arrivent en UTC et s'affichent dans le fuseau Africa/Dakar, quel que soit le téléphone. */
const FORMAT = new Intl.DateTimeFormat('fr-FR', {
  timeZone: 'Africa/Dakar',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
});

export function heureDakar(instant: Date): string {
  return FORMAT.format(instant);
}
