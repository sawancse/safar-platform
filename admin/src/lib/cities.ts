/** Other name or spelling → the one we compare with. Same list as OTHER_NAMES in ServiceCoverage.java (services-service). */
const CITY_NAMES: [string, string][] = [
  ['bengaluru', 'bangalore'],
  ['bangaluru', 'bangalore'],
  ['banglore', 'bangalore'],
  ['gurugram', 'gurgaon'],
  ['bombay', 'mumbai'],
  ['madras', 'chennai'],
  ['calcutta', 'kolkata'],
  ['new delhi', 'delhi'],
  ['devghar', 'deoghar'],
  ['mysuru', 'mysore'],
  ['mangaluru', 'mangalore'],
  ['poona', 'pune'],
  ['baroda', 'vadodara'],
  ['banaras', 'varanasi'],
  ['benares', 'varanasi'],
  ['allahabad', 'prayagraj'],
  ['cochin', 'kochi'],
  ['trivandrum', 'thiruvananthapuram'],
  ['vizag', 'visakhapatnam'],
  ['pondicherry', 'puducherry'],
  ['hyderbad', 'hyderabad'],
  ['tribeniganj', 'triveniganj'],
];

/** ' mahadevapura bangalore ': lowercase words between spaces, one spelling per city, so whole words can be compared. */
export const cityWords = (s: string) => CITY_NAMES.reduce((text, [other, name]) => text.split(` ${other} `).join(` ${name} `),
  ` ${s.toLowerCase().replace(/[^a-z\u0900-\u097f]+/g, ' ').trim()} `);

/** For a filter box: part of the name as written ('beng'), or the same city under another name. */
export const cityMatches = (city: string | undefined, typed: string) => {
  const t = typed.trim().toLowerCase(), c = city ?? '';
  return !t || c.toLowerCase().includes(t) || (!!cityWords(t).trim() && cityWords(c).includes(cityWords(t)));
};
