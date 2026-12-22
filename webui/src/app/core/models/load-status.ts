/** a list on its way, shown, or failed */
export type LoadStatus = 'loading' | 'ready' | 'error';

/** an album, artist or playlist of a URL: on its way, shown, not on the server, or failed */
export type DetailStatus = LoadStatus | 'notFound';
