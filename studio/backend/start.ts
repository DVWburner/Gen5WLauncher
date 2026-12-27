import { createStudio } from './app.ts'

const app = createStudio()
const address = await app.listen({ port: 8471, host: '127.0.0.1' })
console.log('Open Gen5W Studio at ' + address + '/  •  Press Ctrl+C to stop.')
