import { useEffect, useState } from 'react';

/** The ids another page sent along in the URL, read once and then removed from it. */
export function useEntryQuery(): URLSearchParams {
  const [query] = useState(() => new URLSearchParams(window.location.search));
  useEffect(() => {
    if (window.location.search) window.history.replaceState(null, '', window.location.pathname);
  }, []);
  return query;
}
