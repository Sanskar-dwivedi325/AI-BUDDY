const links = [
  { href: '/privacy', label: 'Privacy Policy' },
  { href: '/about', label: 'About Us' },
  { href: '/contact', label: 'Contact Us' },
  { href: '/terms', label: 'Terms and Conditions' },
];

export function SiteFooter({ path }: { path: string }) {
  return <footer className="site-footer">
    <div className="site-footer-inner">
      <span className="site-footer-brand">AI Buddy</span>
      <nav aria-label="Footer">
        {links.map(({ href, label }) =>
          <a key={href} href={href} aria-current={path === href ? 'page' : undefined}>{label}</a>)}
      </nav>
    </div>
  </footer>;
}
