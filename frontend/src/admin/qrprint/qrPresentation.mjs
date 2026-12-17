// @ts-check
import QRCode from "qrcode";

/**
 * Shared by the LAN preview gateway and the browser demo. The caller supplies
 * the origin that the scanning device should use.
 * @param {string} origin
 * @param {{token:string, revision:string, issuedAt:string}} current
 * @param {string} [occurrenceId]
 */
export async function createPrintableQr(origin, current, occurrenceId) {
  const url = new URL(occurrenceId ? "/qr-event" : "/qr-check-in", origin);
  const fields = new URLSearchParams({ qr: current.token });
  if (occurrenceId) fields.set("occurrence", occurrenceId);
  url.hash = fields.toString();
  const options = { errorCorrectionLevel: /** @type {const} */ ("M") };
  const qr = QRCode.create(url.href, options).modules;
  const image = await QRCode.toDataURL(url.href, {
    ...options,
    width: 540,
    margin: 4,
  });
  return {
    revision: current.revision,
    issuedAt: current.issuedAt,
    url: url.href,
    image,
    grid: { size: qr.size, cells: qr.data.join("") },
  };
}
