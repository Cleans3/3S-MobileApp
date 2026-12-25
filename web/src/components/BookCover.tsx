/** Only https covers are fetched, and without a referrer. */
export function BookCover({ url, large = false }: { url: string | null; large?: boolean }) {
  if (!url?.startsWith('https://')) return null;
  return <img src={url} alt="" className={large ? 'cover-large' : 'cover-thumb'} referrerPolicy="no-referrer" />;
}
