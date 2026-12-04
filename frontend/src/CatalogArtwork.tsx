import { useState } from 'react'
import type { ReactNode } from 'react'
import bigBuckBunny from './assets/catalog/big-buck-bunny.jpg'
import bongJoonHo from './assets/catalog/bong-joon-ho.jpg'
import christopherNolan from './assets/catalog/christopher-nolan.jpg'

type ReviewedArtwork = {
  image: string
  source: string
  author: string
  license: string
  licenseUrl: string
}

// This local list contains only artwork cleared for catalog display in AF-05.
export const featuredPoster = { qid: 'Q282456', title: 'Big Buck Bunny' }

const posters: Readonly<Record<string, ReviewedArtwork>> = {
  [featuredPoster.qid]: {
    image: bigBuckBunny,
    source: 'https://commons.wikimedia.org/wiki/File:Peach_Bunny_Poster.jpg',
    author: '© Blender Foundation / bigbuckbunny.org',
    license: 'CC BY 3.0',
    licenseUrl: 'https://creativecommons.org/licenses/by/3.0/',
  },
}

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

function Artwork({ asset, alt, className, fallback }: {
  asset?: ReviewedArtwork; alt: string; className: string; fallback?: ReactNode
}) {
  const [failedImage, setFailedImage] = useState<string>()
  if (!asset || failedImage === asset.image) return fallback ?? null

  return (
    <figure className={`catalog-artwork ${className}`}>
      <img src={asset.image} alt={alt} loading="lazy" decoding="async" onError={() => setFailedImage(asset.image)} />
      <figcaption>
        <a href={asset.source}>{asset.author}</a>{' · '}
        <a href={asset.licenseUrl}>{asset.license}</a>
        {' · Resized'}
      </figcaption>
    </figure>
  )
}

export function FilmPoster({ qid, title, className = '' }: { qid?: string | null; title: string; className?: string }) {
  return <Artwork asset={qid ? posters[qid] : undefined} alt={`Poster for ${title}`} className={className} />
}

export function DirectorPortrait({ qid, name }: { qid?: string | null; name: string }) {
  const initials = name.trim().split(/\s+/).slice(0, 2).map(part => Array.from(part)[0]).join('')
  return (
    <Artwork asset={qid ? portraits[qid] : undefined} alt={`Portrait of ${name}`} className="director-portrait"
      fallback={<span className="director-placeholder" aria-hidden="true">{initials}</span>} />
  )
}
