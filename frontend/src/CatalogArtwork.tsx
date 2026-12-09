import { useEffect, useState } from 'react'
import { useI18n } from './i18n'

type ReviewedArtwork = {
  image: string
  sourceUrl: string
  author: string
  license: string
  licenseUrl: string
  modifications: string | null
}

export function DirectorPortrait({ id, name, portraitUrl }: { id: number; name: string; portraitUrl?: string | null }) {
  const { t } = useI18n()
  const [asset, setAsset] = useState<ReviewedArtwork>()
  const [checkedId, setCheckedId] = useState<number>()
  const [failedImage, setFailedImage] = useState<string>()

  useEffect(() => {
    let request: AbortController | undefined
    function load() {
      request?.abort()
      const current = new AbortController()
      request = current
      void fetch('/api/directors/' + id + '/portrait', {
        cache: 'no-store',
        signal: AbortSignal.any([current.signal, AbortSignal.timeout(10000)]),
      }).then(async response => {
        const next = response.ok ? await response.json() as ReviewedArtwork : undefined
        if (!current.signal.aborted) {
          setAsset(next)
          setCheckedId(id)
        }
      }).catch(() => {
        if (!current.signal.aborted) {
          setAsset(undefined)
          setCheckedId(id)
        }
      })
    }

    function restore(event: PageTransitionEvent) {
      if (event.persisted) load()
    }

    load()
    window.addEventListener('pageshow', restore)
    return () => {
      request?.abort()
      window.removeEventListener('pageshow', restore)
    }
  }, [id])

  if (checkedId === id && asset && failedImage !== asset.image) {
    return (
      <figure className="catalog-artwork director-portrait">
        <img src={asset.image} alt={t('director.portraitAlt', { name })} loading="lazy" decoding="async" onError={() => setFailedImage(asset.image)} />
        <figcaption>
          <a href={asset.sourceUrl}>{asset.author}</a>{' · '}
          <a href={asset.licenseUrl}>{asset.license}</a>
          {asset.modifications && ' · ' + asset.modifications}
        </figcaption>
      </figure>
    )
  }

  if (checkedId === id && portraitUrl && failedImage !== portraitUrl) {
    return (
      <figure className="catalog-artwork director-portrait">
        <img src={portraitUrl} alt={t('director.portraitAlt', { name })} loading="lazy" decoding="async" onError={() => setFailedImage(portraitUrl)} />
      </figure>
    )
  }

  const initials = name.trim().split(/\s+/).slice(0, 2).map(part => Array.from(part)[0]).join('')
  return <span className="director-placeholder" aria-hidden="true">{initials}</span>
}
