export function PrivacyNotice() {
  return (
    <section className="hero privacy-notice">
      <h1>Privacy &amp; data</h1>
      <p className="notice">
        AfterFrame is an invite-only film journal. This notice explains what personal data is stored, how it is used
        for recommendations, how long it is kept, and how you can remove it during the invited trial.
      </p>

      <h2>Private by default</h2>
      <p>
        Your watched status, watchlist, viewing dates, half-star ratings, private notes, nickname, and avatar belong
        only to your account. Other members and administrators cannot browse or modify your private film records or
        notes.
      </p>

      <h2>How your records are used for recommendations</h2>
      <p>
        Personalized recommendations run on AfterFrame&apos;s server using your watched list (to exclude films you have
        already seen), your film ratings and director history, and your watchlist.
      </p>
      <p>
        When natural-language recommendation interpretation is enabled, only the request text you type (for example, a
        maximum runtime) is processed to extract viewing constraints. Your email address, session ID, ratings, viewing
        history, and private notes are not sent to external AI providers.
      </p>

      <h2>Data retention</h2>
      <ul>
        <li>
          Account details, viewing records, ratings, notes, and optional profile settings remain stored while your
          account is active.
        </li>
        <li>
          Sign-in sessions expire after 30 minutes of inactivity and are cleared when you sign out or when the server
          restarts.
        </li>
        <li>
          Email verification and password-reset tokens are single-use and expire automatically (default 30 minutes).
        </li>
        <li>
          Administrative audit logs record operational events (such as invitation issuance or catalog edits) and never
          store your private notes or ratings.
        </li>
      </ul>

      <h2>Managing or deleting your data</h2>
      <p>
        You can edit or clear any viewing status, rating, or private note from a film&apos;s detail page at any time,
        and update or remove your nickname and avatar on your <a href="/account">Account</a> page.
      </p>
      <p>
        During the invited trial, to request full account and private-data deletion, contact the AfterFrame
        administrator who invited you. Removed records are deleted from active tables and expire from database backups
        as backup retention rolls over.
      </p>

      <h2>Catalog sources and imagery</h2>
      <p>
        Film and director facts are sourced from Wikidata (CC0) with source links shown on each catalog page.
        AfterFrame displays text covers by default and only shows individually reviewed, attributed images.
      </p>

      <p className="account-links">
        <a href="/">Return to the film catalog</a>
      </p>
    </section>
  )
}
