import { useState } from 'react'
import bongJoonHo from './assets/catalog/bong-joon-ho.jpg'
import christopherNolan from './assets/catalog/christopher-nolan.jpg'

type ReviewedArtwork = {
  image: string
  source: string
  author: string
  license: string
  licenseUrl: string
}

// This local list contains only portraits cleared for catalog display in AF-05.
const portraits: Readonly<Record<string, ReviewedArtwork>> = {
  Q25191: {
    image: christopherNolan,
    source: 'https://commons.wikimedia.org/wiki/File:ChristopherNolan-byPhilipRomano_(cropped).jpg',
    author: 'PhilipRomano',
    license: 'CC BY-SA 4.0',
    licenseUrl: 'https://creativecommons.org/licenses/by-sa/4.0/',
  },
  Q495980: {
    image: bongJoonHo,
    source: 'https://commons.wikimedia.org/wiki/File:Bong_Joon-ho_2017.jpg',
    author: 'Dick Thomas Johnson',
    license: 'CC BY 2.0',
    licenseUrl: 'https://creativecommons.org/licenses/by/2.0/',
  },
}

export function DirectorPortrait({ qid, name }: { qid?: string | null; name: string }) {
  const asset = qid ? portraits[qid] : undefined
  const [failedImage, setFailedImage] = useState<string>()
  if (!asset || failedImage === asset.image) {
    const initials = name.trim().split(/\s+/).slice(0, 2).map(part => Array.from(part)[0]).join('')
    return <span className="director-placeholder" aria-hidden="true">{initials}</span>
  }

  return (
    <figure className="catalog-artwork director-portrait">
      <img src={asset.image} alt={`Portrait of ${name}`} loading="lazy" decoding="async" onError={() => setFailedImage(asset.image)} />
      <figcaption>
        <a href={asset.source}>{asset.author}</a>{' · '}
        <a href={asset.licenseUrl}>{asset.license}</a>
        {' · Resized'}
      </figcaption>
    </figure>
  )
}
