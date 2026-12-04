import type { CatProfile, CollectionRecord, PhotoRecord, SearchFilters } from '../types';

const stopWords = new Set(['a', 'an', 'the', 'in', 'on', 'at', 'of', 'and', 'or', 'with', 'to', 'next', 'beside', 'by', 'from', 'show', 'find', 'me', 'my', 'please', 'photo', 'photos', 'picture', 'pictures', 'image', 'images', 'that', 'where', 'is', 'was']);
const synonyms: Record<string, string> = {
  asleep: 'sleeping', sleep: 'sleeping', sleepy: 'sleeping', eepy: 'sleeping', nap: 'sleeping', naps: 'sleeping', napping: 'sleeping',
  loaves: 'loaf', loafing: 'loaf', boxes: 'box', baskets: 'basket', cats: 'cat', kittens: 'kitten', toys: 'toy', paws: 'paw',
  favourites: 'favorite', favouritesonly: 'favorite', favorites: 'favorite', favourite: 'favorite',
};
const months = ['january', 'february', 'march', 'april', 'may', 'june', 'july', 'august', 'september', 'october', 'november', 'december'];

export function normalizeText(value: string): string {
  return value.normalize('NFKD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/[^\p{L}\p{N}\s]/gu, ' ').replace(/\s+/g, ' ').trim();
}

export function normalizeTag(value: string): string {
  return normalizeText(value).slice(0, 60);
}

export function cleanTags(tags: readonly string[] = []): string[] {
  return [...new Set(tags.filter((tag) => typeof tag === 'string').map(normalizeTag).filter(Boolean))].slice(0, 50);
}

function tokens(value: string) {
  return normalizeText(value).split(/\s+/).filter(Boolean).map((word) => synonyms[word] ?? word);
}

export function visibleTags(photo: Pick<PhotoRecord, 'tags' | 'suggestedTags' | 'rejectedTags'>): string[] {
  const rejected = new Set(cleanTags(photo.rejectedTags));
  return cleanTags([...photo.tags, ...photo.suggestedTags.filter((tag) => !rejected.has(normalizeTag(tag)))]);
}

function matchesFilters(photo: PhotoRecord, filters: SearchFilters) {
  const requiredCats = [...(filters.catIds ?? []), ...(filters.catId ? [filters.catId] : [])];
  if (!requiredCats.every((id) => photo.catIds.includes(id))) return false;
  if (filters.favoritesOnly && !photo.favorite) return false;
  const tagSet = new Set(visibleTags(photo).flatMap(tokens));
  const requiredTags = [...(filters.tags ?? []), ...(filters.tag ? [filters.tag] : [])];
  if (!requiredTags.every((tag) => tokens(tag).every((token) => tagSet.has(token)))) return false;
  const date = photo.capturedAt ?? photo.importedAt;
  if (filters.from && date < filters.from) return false;
  if (filters.to && date.slice(0, 10) > filters.to.slice(0, 10)) return false;
  return true;
}

/** Metadata search with explicit synonym expansion. This does not inspect pixels. */
export function searchPhotos(
  photos: readonly PhotoRecord[], cats: readonly CatProfile[], query: string,
  filters: SearchFilters = {}, now = new Date(),
): PhotoRecord[] {
  let normalized = normalizeText(query);
  const matchingCats = cats.filter((cat) => [cat.name, cat.nickname, ...cat.aliases].filter(Boolean).some((name) => {
    const candidate = normalizeText(name!);
    return candidate && (` ${normalized} `).includes(` ${candidate} `);
  }));
  for (const cat of matchingCats) {
    for (const name of [cat.name, cat.nickname, ...cat.aliases].filter(Boolean)) {
      const value = normalizeText(name!);
      normalized = (` ${normalized} `).split(` ${value} `).join(' ').trim();
    }
  }
  const yearMatch = normalized.match(/\b(19\d{2}|20\d{2}|21\d{2})\b/);
  let requestedYear = yearMatch ? Number(yearMatch[0]) : undefined;
  if (yearMatch) normalized = normalized.replace(yearMatch[0], ' ');
  const requestedMonth = months.findIndex((month) => (` ${normalized} `).includes(` ${month} `));
  if (requestedMonth !== -1) {
    if (normalized.includes(`last ${months[requestedMonth]}`) && requestedYear === undefined) {
      requestedYear = requestedMonth < now.getMonth() ? now.getFullYear() : now.getFullYear() - 1;
    }
    normalized = normalized.replace(`last ${months[requestedMonth]}`, ' ').replace(months[requestedMonth], ' ');
  }
  let requestedDay: string | undefined;
  if (/\btoday\b/.test(normalized) || /\byesterday\b/.test(normalized)) {
    const day = new Date(now);
    if (/\byesterday\b/.test(normalized)) day.setDate(day.getDate() - 1);
    requestedDay = `${day.getFullYear()}-${String(day.getMonth() + 1).padStart(2, '0')}-${String(day.getDate()).padStart(2, '0')}`;
    normalized = normalized.replace(/\b(today|yesterday)\b/g, ' ');
  }
  const terms = [...new Set(tokens(normalized).filter((word) => !stopWords.has(word)))];
  const favoritesOnly = terms.includes('favorite') || filters.favoritesOnly;
  const textTerms = terms.filter((word) => word !== 'favorite');
  return photos.filter((photo) => {
    if (!matchesFilters(photo, { ...filters, favoritesOnly })) return false;
    if (matchingCats.length && !matchingCats.every((cat) => photo.catIds.includes(cat.id))) return false;
    const date = new Date(photo.capturedAt ?? photo.importedAt);
    if (requestedYear !== undefined && date.getUTCFullYear() !== requestedYear) return false;
    if (requestedMonth !== -1 && date.getUTCMonth() !== requestedMonth) return false;
    if (requestedDay && (photo.capturedAt ?? photo.importedAt).slice(0, 10) !== requestedDay) return false;
    return true;
  }).map((photo) => {
    const assignedCats = cats.filter((cat) => photo.catIds.includes(cat.id));
    const labels = new Set(tokens([...visibleTags(photo), ...(assignedCats.length ? ['cat'] : []), ...assignedCats.flatMap((cat) => [cat.name, ...cat.aliases])].join(' ')));
    const caption = new Set(tokens(photo.caption));
    const rest = new Set(tokens([photo.fileName, photo.ocrText, photo.sourceUrl, photo.analysis?.description].filter(Boolean).join(' ')));
    let score = 0;
    let matched = 0;
    for (const term of textTerms) {
      if (labels.has(term)) { score += 5; matched++; }
      else if (caption.has(term)) { score += 4; matched++; }
      else if (rest.has(term)) { score += 2; matched++; }
      else if (term.length >= 3 && [...labels, ...caption, ...rest].some((word) => word.startsWith(term))) { score += 1; matched++; }
    }
    // Require every meaningful term, so a specific memory isn't replaced by unrelated hits.
    return { photo, score, matches: matched === textTerms.length };
  }).filter((item) => item.matches).sort((a, b) => b.score - a.score || b.photo.importedAt.localeCompare(a.photo.importedAt)).map((item) => item.photo);
}

export function collectionPhotos(collection: CollectionRecord, photos: readonly PhotoRecord[]): PhotoRecord[] {
  const manual = new Set(collection.photoIds);
  const excluded = new Set(collection.excludedPhotoIds ?? []);
  return photos.filter((photo) => !excluded.has(photo.id) && (manual.has(photo.id) || (collection.rule !== undefined && matchesFilters(photo, collection.rule))));
}

/** Choose a small varied set; favorites are a signal, never proof of sentimental value. */
export function curateExhibition(photos: readonly PhotoRecord[], count = 6, recentlyShown: readonly string[] = []): PhotoRecord[] {
  const recent = new Set(recentlyShown);
  const remaining = [...photos];
  const selected: PhotoRecord[] = [];
  const usedDays = new Set<string>();
  const usedCats = new Set<string>();
  while (selected.length < count && remaining.length) {
    remaining.sort((a, b) => {
      const rank = (photo: PhotoRecord) => (photo.favorite ? 5 : 0) + (recent.has(photo.id) ? -6 : 0)
        + (usedDays.has((photo.capturedAt ?? photo.importedAt).slice(0, 10)) ? -3 : 2)
        + (photo.catIds.some((id) => !usedCats.has(id)) ? 2 : 0);
      return rank(b) - rank(a) || b.importedAt.localeCompare(a.importedAt);
    });
    const photo = remaining.shift()!;
    selected.push(photo);
    usedDays.add((photo.capturedAt ?? photo.importedAt).slice(0, 10));
    photo.catIds.forEach((id) => usedCats.add(id));
  }
  return selected;
}
