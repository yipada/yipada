/**
 * Check the server URL and remove trailing slashes.
 * There is no default, because every Yipada server is self-hosted.
 */
export function normalizeBaseUrl(baseUrl: string | undefined): string {
  const url = baseUrl?.trim();

  if (!url) {
    throw new Error("Yipada: baseUrl is required. Set it to the URL of your Yipada server, for example 'https://yipada.example.com'.");
  }

  if (!/^https?:\/\/[^/]/i.test(url)) {
    throw new Error(`Yipada: baseUrl must start with http:// or https://, got '${url}'.`);
  }

  return url.replace(/\/+$/, '');
}
