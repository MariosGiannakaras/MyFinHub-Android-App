// Only the hosted disposable loopback test uses this synthetic revocation feed.
// A synthetic PKI cannot use Google's real-world revocation list. Production
// server source, configuration and fetch policy are untouched.
if (process.env.SUPABASE_URL !== 'http://127.0.0.1:54321' ||
    process.env.RHEOMIQ_HOST !== '127.0.0.1' ||
    process.env.MYFINHUB_APP_VERSION !== 'android-isolated-qa') {
  throw new Error('Synthetic attestation feed requires the isolated test server');
}
const original = globalThis.fetch;
globalThis.fetch = (input, init) =>
  input === 'https://android.googleapis.com/attestation/status'
    ? Promise.resolve(new Response(JSON.stringify({entries:{}}), {status:200}))
    : original(input, init);
