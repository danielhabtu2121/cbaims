/**
 * Centralized error sanitization utility.
 * Ensures raw Java/Spring exceptions, SQL/JDBC/Oracle details, HTTP status codes,
 * HTML proxy snippets, internal UUIDs, and developer-only rule codes never leak to end users.
 */

const TECHNICAL_PATTERNS: Array<[RegExp, string]> = [
  [/PSQLException|org\.hibernate|JDBC|Hibernate|SQL \[|violates check constraint|violates foreign key|duplicate key|column .* does not exist|relation .* does not exist|invalid input syntax/i,
    'We could not save or retrieve your data due to a system processing issue. Please verify your inputs or try again shortly.'],
  [/NullPointerException|IndexOutOfBoundsException|ClassCastException|IllegalArgumentException|IllegalStateException|NumberFormatException|EntityNotFoundException|Unable to find com\.bank\.cims/i,
    'We encountered an unexpected issue while processing your request. Please refresh and try again.'],
  [/JsonProcessingException|Unable to encode requested changes|Failed to parse|Unable to read proposed/i,
    'We could not process the submitted record changes. Please refresh and try again.'],
  [/ORA-\d+|TNS:|oracle\.net|STVWCBS_|CbsSyncException|Oracle JDBC|Oracle connection error|Schema validation query failed/i,
    'Core Banking synchronization is temporarily unavailable. Please try again shortly or contact IT Support.'],
  [/truststore file not found|AD_UNAVAILABLE|LDAP|LDAPS|SimpleLdap|CommunicationException/i,
    'Corporate directory sign-in is temporarily unavailable. Please try again shortly or contact IT Support.'],
  [/SHA-256 hashing error|Token generation failure/i,
    'Unable to complete authentication right now. Please try again in a moment.'],
  [/environment variables not configured|CBAIMS_SMS_|CBAIMS_SMTP_/i,
    'Messaging gateway credentials are not configured on the server. Please contact IT Operations.'],
  [/Request Entity Too Large|HTTP 413|exceeds .* size|MaxUploadSizeExceededException|body size ceiling/i,
    'The attached file is too large to upload. Please reduce the file size and try again.'],
  [/Failed to fetch|NetworkError|ERR_CONNECTION|ECONNREFUSED|timeout|502 Bad Gateway|503 Service Unavailable|504 Gateway/i,
    'The service is temporarily unreachable. Please check your connection and try again shortly.'],
];

export function toUserFriendlyError(
  err: unknown,
  fallback = 'We could not complete your request. Please try again.'
): string {
  let raw = '';
  if (typeof err === 'string') {
    raw = err;
  } else if (err && typeof err === 'object') {
    const anyErr = err as any;
    raw = String(anyErr.userMessage || anyErr.message || anyErr.error || '');
  }

  raw = raw.replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' ').trim();
  if (!raw || raw === '[object Object]') {
    return fallback;
  }

  for (const [pattern, friendly] of TECHNICAL_PATTERNS) {
    if (pattern.test(raw)) {
      return friendly;
    }
  }

  let cleaned = raw
    // Strip "(HTTP 400)" / "Service Error (HTTP 502): ..." / "Request failed with HTTP 500"
    .replace(/^(Service Error|Request Rejected|Unexpected Non-JSON Response)\s*\(HTTP\s*\d+\)\s*:?\s*/i, '')
    .replace(/\(HTTP\s*\d+(?::[^)]*)?\)/gi, '')
    .replace(/Request failed with HTTP\s*\d+\.?/gi, fallback)
    .replace(/HTTP\s*\d{3}/gi, '')
    // Strip developer/spec error prefixes
    .replace(/^(US-\d+(?:\.\d+)?\s*Validation Failed|Rule Violation|Haircut Rule Violation|Valuation Date Rule Violation|Field Validation Rule Violation|Required Request Rule Violation|Invalid Parameter Format|Organizational Scope Violation|Organizational Scope Error|Dual-Control Violation|Portfolio Scope Enforcement Error|Branch Authorization Error|Customer isolation violation|Authorization Error|Invalid state transition)\s*:\s*/gi, '')
    // Strip spec codes like (BR-18), (BR-16), (US-04.5), (authStat='U'), (authStat=U)
    .replace(/\s*\((?:BR|US)-\d+(?:\.\d+)?\)/gi, '')
    .replace(/\s*\(authStat\s*=\s*['"]?[A-Z]['"]?\)/gi, '')
    .replace(/\s*\(Auth:\s*[A-Z]\)/gi, '')
    // Clean developer phrases
    .replace(/Auto-generated dummy policy numbers are prohibited\.?/gi, '')
    .replace(/Default insurer assignment is prohibited\.?/gi, '')
    .replace(/Zero fallback permitted\.?/gi, '')
    .replace(/\s+/g, ' ')
    .trim();

  if (!cleaned || cleaned.length < 3) {
    return fallback;
  }

  return cleaned;
}
