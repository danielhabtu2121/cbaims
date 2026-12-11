/**
 * Official Ethiopian administrative location hierarchy for CBAIMS collateral registration.
 *
 * Includes the 12 Regional States and 2 Chartered City Administrations,
 * dependent Sub-Cities / Zones / Special Woredas, major cities/towns for suggestions,
 * and verified Woreda / Kebele counts where officially numbered (Addis Ababa & Dire Dawa)
 * or named (Harari Region). All fields retain a manual-entry fallback when an unlisted
 * value is needed.
 */

export interface EthiopiaSubdivision {
  name: string;
  woredas?: string[];
}

export interface EthiopiaRegionDefinition {
  name: string;
  defaultCity?: string;
  majorCities: string[];
  subdivisionLabel: 'Sub-City' | 'Zone / Special Woreda' | 'District / Woreda';
  subdivisions: EthiopiaSubdivision[];
}

const buildNumberedWoredas = (count: number, prefix = 'Woreda'): string[] =>
  Array.from({ length: count }, (_, idx) => `${prefix} ${String(idx + 1).padStart(2, '0')}`);

export const MANUAL_ENTRY_OPTION = '__MANUAL__';

export const ETHIOPIA_REGIONS: EthiopiaRegionDefinition[] = [
  {
    name: 'Addis Ababa',
    defaultCity: 'Addis Ababa',
    majorCities: ['Addis Ababa'],
    subdivisionLabel: 'Sub-City',
    subdivisions: [
      { name: 'Addis Ketema', woredas: buildNumberedWoredas(9) },
      { name: 'Akaki Kaliti', woredas: buildNumberedWoredas(13) },
      { name: 'Arada', woredas: buildNumberedWoredas(10) },
      { name: 'Bole', woredas: buildNumberedWoredas(14) },
      { name: 'Gullele', woredas: buildNumberedWoredas(10) },
      { name: 'Kirkos', woredas: buildNumberedWoredas(11) },
      { name: 'Kolfe Keranio', woredas: buildNumberedWoredas(15) },
      { name: 'Lemi Kura', woredas: buildNumberedWoredas(10) },
      { name: 'Lideta', woredas: buildNumberedWoredas(10) },
      { name: 'Nifas Silk-Lafto', woredas: buildNumberedWoredas(14) },
      { name: 'Yeka', woredas: buildNumberedWoredas(13) },
    ],
  },
  {
    name: 'Dire Dawa',
    defaultCity: 'Dire Dawa',
    majorCities: ['Dire Dawa'],
    subdivisionLabel: 'District / Woreda',
    subdivisions: [
      { name: 'Dire Dawa City Proper', woredas: buildNumberedWoredas(9, 'Kebele') },
      { name: 'Gurgura' },
    ],
  },
  {
    name: 'Oromia Region',
    majorCities: ['Adama', 'Jimma', 'Bishoftu', 'Shashamane', 'Nekemte', 'Ambo', 'Asella', 'Sebeta', 'Burayu', 'Dukem', 'Gelan', 'Modjo', 'Ziway (Batu)', 'Robé', 'Bedele', 'Metu', 'Haramaya', 'Chiro', 'Yabelo'],
    subdivisionLabel: 'Zone / Special Woreda',
    subdivisions: [
      { name: 'Adama Special Zone' },
      { name: 'Arsi Zone' },
      { name: 'Bale Zone' },
      { name: 'Borena Zone' },
      { name: 'Buno Bedele Zone' },
      { name: 'East Bale Zone' },
      { name: 'East Borena Zone' },
      { name: 'East Hararghe Zone' },
      { name: 'East Shewa Zone' },
      { name: 'East Welega Zone' },
      { name: 'Guji Zone' },
      { name: 'Horo Guduru Welega Zone' },
      { name: 'Illubabor Zone' },
      { name: 'Jimma Special Zone' },
      { name: 'Jimma Zone' },
      { name: 'Kelam Welega Zone' },
      { name: 'North Shewa Zone' },
      { name: 'Oromia Special Zone Surrounding Finfinne' },
      { name: 'Southwest Shewa Zone' },
      { name: 'West Arsi Zone' },
      { name: 'West Guji Zone' },
      { name: 'West Hararghe Zone' },
      { name: 'West Shewa Zone' },
      { name: 'West Welega Zone' },
    ],
  },
  {
    name: 'Amhara Region',
    majorCities: ['Bahir Dar', 'Gondar', 'Dessie', 'Debre Birhan', 'Debre Markos', 'Kombolcha', 'Woldiya', 'Debre Tabor', 'Injibara', 'Kemise', 'Finote Selam'],
    subdivisionLabel: 'Zone / Special Woreda',
    subdivisions: [
      { name: 'Agew Awi Zone' },
      { name: 'Bahir Dar Special Zone' },
      { name: 'Central Gondar Zone' },
      { name: 'East Gojjam Zone' },
      { name: 'North Gojjam Zone' },
      { name: 'North Gondar Zone' },
      { name: 'North Shewa Zone' },
      { name: 'North Wollo Zone' },
      { name: 'Oromia Zone' },
      { name: 'South Gondar Zone' },
      { name: 'South Wollo Zone' },
      { name: 'Wag Hemra Zone' },
      { name: 'West Gojjam Zone' },
      { name: 'West Gondar Zone' },
    ],
  },
  {
    name: 'Tigray Region',
    majorCities: ['Mekelle', 'Adigrat', 'Axum', 'Shire (Inda Selassie)', 'Adwa', 'Alamata', 'Humera', 'Wukro'],
    subdivisionLabel: 'Zone / Special Woreda',
    subdivisions: [
      { name: 'Central Zone' },
      { name: 'Eastern Zone' },
      { name: 'Mekelle Special Zone' },
      { name: 'North Western Zone' },
      { name: 'South Eastern Zone' },
      { name: 'Southern Zone' },
      { name: 'Western Zone' },
    ],
  },
  {
    name: 'Sidama Region',
    majorCities: ['Hawassa', 'Yirgalem', 'Aleta Wondo', 'Daye', 'Bensa'],
    subdivisionLabel: 'Zone / Special Woreda',
    subdivisions: [
      { name: 'Hawassa City Administration' },
      { name: 'Central Sidama Zone' },
      { name: 'Eastern Sidama Zone' },
      { name: 'Northern Sidama Zone' },
      { name: 'Southern Sidama Zone' },
    ],
  },
  {
    name: 'Central Ethiopia Region',
    majorCities: ['Hosanna', 'Welkite', 'Worabe', 'Durame', 'Halaba Kulito', 'Butajira', 'Saja'],
    subdivisionLabel: 'Zone / Special Woreda',
    subdivisions: [
      { name: 'Gurage Zone' },
      { name: 'Hadiya Zone' },
      { name: 'Halaba Zone' },
      { name: 'Kebena Special Woreda' },
      { name: 'Kembata Tembaro Zone' },
      { name: 'Maraqo Special Woreda' },
      { name: 'Silte Zone' },
      { name: 'Yem Special Woreda' },
    ],
  },
  {
    name: 'South Ethiopia Region',
    majorCities: ['Wolaita Sodo', 'Arba Minch', 'Dilla', 'Jinka', 'Karat (Konso)', 'Sawla'],
    subdivisionLabel: 'Zone / Special Woreda',
    subdivisions: [
      { name: 'Ale Zone' },
      { name: 'Amaro Special Woreda' },
      { name: 'Ari Zone' },
      { name: 'Basketo Zone' },
      { name: 'Burji Zone' },
      { name: 'Dirashe Special Woreda' },
      { name: 'Gamo Zone' },
      { name: 'Gedeo Zone' },
      { name: 'Konso Zone' },
      { name: 'Koore Zone' },
      { name: 'South Omo Zone' },
      { name: 'Wolaita Zone' },
    ],
  },
  {
    name: "Southwest Ethiopia Peoples' Region",
    majorCities: ['Bonga', 'Tepi', 'Mizan Teferi', 'Tarcha', 'Masha'],
    subdivisionLabel: 'Zone / Special Woreda',
    subdivisions: [
      { name: 'Bench Sheko Zone' },
      { name: 'Dawro Zone' },
      { name: 'Keffa Zone' },
      { name: 'Konta Zone' },
      { name: 'Sheka Zone' },
      { name: 'West Omo Zone' },
    ],
  },
  {
    name: 'Somali Region',
    majorCities: ['Jijiga', 'Gode', 'Kebri Dehar', 'Degehabur', 'Warder', 'Fik', 'Shinile'],
    subdivisionLabel: 'Zone / Special Woreda',
    subdivisions: [
      { name: 'Afder Zone' },
      { name: 'Dhawa Zone' },
      { name: 'Dollo Zone' },
      { name: 'Erer Zone' },
      { name: 'Fafan Zone' },
      { name: 'Jarar Zone' },
      { name: 'Korahe Zone' },
      { name: 'Liben Zone' },
      { name: 'Nogob Zone' },
      { name: 'Shabelle Zone' },
      { name: 'Sitti Zone' },
    ],
  },
  {
    name: 'Afar Region',
    majorCities: ['Semera', 'Logiya', 'Awash', 'Dubti', 'Chifra', 'Abala'],
    subdivisionLabel: 'Zone / Special Woreda',
    subdivisions: [
      { name: 'Zone 1 (Awsi Rasu)' },
      { name: 'Zone 2 (Kilbet Rasu)' },
      { name: 'Zone 3 (Gabi Rasu)' },
      { name: 'Zone 4 (Fanti Rasu)' },
      { name: 'Zone 5 (Hari Rasu)' },
      { name: 'Argobba Special Woreda' },
    ],
  },
  {
    name: 'Benishangul-Gumuz Region',
    majorCities: ['Asosa', 'Gilgel Beles', 'Pawe', 'Kamashi'],
    subdivisionLabel: 'Zone / Special Woreda',
    subdivisions: [
      { name: 'Asosa Zone' },
      { name: 'Kamashi Zone' },
      { name: 'Metekel Zone' },
      { name: 'Mao Komo Special Woreda' },
    ],
  },
  {
    name: 'Gambela Region',
    majorCities: ['Gambela', 'Itang', 'Meti', 'Akobo'],
    subdivisionLabel: 'Zone / Special Woreda',
    subdivisions: [
      { name: 'Anuak Zone' },
      { name: 'Godere Special Woreda' },
      { name: 'Mezhenger Zone' },
      { name: 'Nuer Zone' },
    ],
  },
  {
    name: 'Harari Region',
    defaultCity: 'Harar',
    majorCities: ['Harar'],
    subdivisionLabel: 'District / Woreda',
    subdivisions: [
      { name: 'Aboker' },
      { name: 'Amir Nur' },
      { name: 'Aw Abadir' },
      { name: 'Erer' },
      { name: 'Jinella' },
      { name: 'Sofi' },
    ],
  },
];

export function findRegionDefinition(regionName?: string | null): EthiopiaRegionDefinition | undefined {
  if (!regionName) return undefined;
  const normalized = regionName.trim().toLowerCase();
  if (!normalized) return undefined;
  return ETHIOPIA_REGIONS.find(
    (r) =>
      r.name.toLowerCase() === normalized ||
      r.name.toLowerCase().replace(/\s+region$/i, '') === normalized.replace(/\s+region$/i, '')
  );
}

export function getSubdivisionsForRegion(regionName?: string | null): EthiopiaSubdivision[] {
  return findRegionDefinition(regionName)?.subdivisions || [];
}

export function getWoredasForSelection(
  regionName?: string | null,
  subdivisionName?: string | null
): string[] {
  const subs = getSubdivisionsForRegion(regionName);
  if (!subdivisionName || subs.length === 0) return [];
  const normSub = subdivisionName.trim().toLowerCase();
  const match = subs.find((s) => s.name.toLowerCase() === normSub);
  return match?.woredas || [];
}

