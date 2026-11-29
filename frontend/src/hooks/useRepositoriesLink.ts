const KEY = 'repositories:search';

/** Remembers the repository list's filters and sort, so a breadcrumb leads back to the same list. */
export function rememberRepositoriesSearch(search: string) {
  sessionStorage.setItem(KEY, search);
}

export const repositoriesLink = () => `/repositories${sessionStorage.getItem(KEY) ?? ''}`;
