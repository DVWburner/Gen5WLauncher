import catalog from './catalog.json' with { type: 'json' }
import metadata from '../../package.json' with { type: 'json' }

export default { ...catalog, studioVersion: metadata.version }
