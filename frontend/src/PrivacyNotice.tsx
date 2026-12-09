import { useI18n } from './i18n'

export function PrivacyNotice() {
  const { t } = useI18n()
  return (
    <section className="hero privacy-notice">
      <h1>{t('privacy.title')}</h1>
      <p className="notice">{t('privacy.intro')}</p>

      <h2>{t('privacy.privateHeading')}</h2>
      <p>{t('privacy.privateBody')}</p>

      <h2>{t('privacy.recsHeading')}</h2>
      <p>{t('privacy.recsBody1')}</p>
      <p>{t('privacy.recsBody2')}</p>

      <h2>{t('privacy.retentionHeading')}</h2>
      <ul>
        <li>{t('privacy.retention1')}</li>
        <li>{t('privacy.retention2')}</li>
        <li>{t('privacy.retention3')}</li>
        <li>{t('privacy.retention4')}</li>
      </ul>

      <h2>{t('privacy.manageHeading')}</h2>
      <p>
        {t('privacy.manageBody1Prefix')}<a href="/account">{t('nav.account')}</a>{t('privacy.manageBody1Suffix')}
      </p>
      <p>{t('privacy.manageBody2')}</p>

      <h2>{t('privacy.sourcesHeading')}</h2>
      <p>{t('privacy.sourcesBody')}</p>

      <p className="account-links">
        <a href="/">{t('site.returnCatalog')}</a>
      </p>
    </section>
  )
}
