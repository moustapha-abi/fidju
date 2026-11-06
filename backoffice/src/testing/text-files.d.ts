/** Fichiers lus comme texte par les tests (`import … with { loader: 'text' }`). */
declare module '*.py' {
  const content: string;
  export default content;
}
