/** Feuille de style lue comme texte dans un test (`import … with { loader: 'text' }`). */
declare module '*.css' {
  const content: string;
  export default content;
}
