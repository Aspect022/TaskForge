import { useEffect, useState, type MouseEvent, type ReactNode } from "react";
import { Console } from "./console/Console";
import { HowItWorks } from "./home/HowItWorks";

export const REPO = "https://github.com/Aspect022/TaskForge";

const TITLES: Record<string, string> = { "/": "TaskForge", "/console": "Console · TaskForge" };

export function App() {
  const [path, setPath] = useState(location.pathname);

  useEffect(() => {
    const sync = () => setPath(location.pathname);
    addEventListener("popstate", sync);
    return () => removeEventListener("popstate", sync);
  }, []);

  useEffect(() => { document.title = TITLES[path] ?? "TaskForge"; }, [path]);

  const link = (to: string, children: ReactNode, className?: string) => (
    <a href={to} className={className} aria-current={path === to ? "page" : undefined}
      onClick={(event: MouseEvent) => {
        if (event.metaKey || event.ctrlKey || event.shiftKey) return;
        event.preventDefault();
        history.pushState(null, "", to);
        setPath(to);
        scrollTo(0, 0);
      }}>{children}</a>
  );

  return (
    <>
      <header className="top band">
        {link("/", <><Logo />TaskForge</>, "brand")}
        <nav aria-label="Main">
          {link("/", "How it works")}
          {link("/console", "Console")}
          <a href={REPO}>GitHub</a>
        </nav>
      </header>
      {path === "/console" ? <Console /> : <HowItWorks consoleLink={(label) => link("/console", label, "button light")} />}
      <footer className="band">
        <span>TaskForge by <a href="https://github.com/Aspect022">Jayesh R L</a></span>
        <a href={`${REPO}/blob/main/TaskForge_PRD.md`}>Read the design document</a>
      </footer>
    </>
  );
}

function Logo() {
  return (
    <svg viewBox="0 0 32 32" width="28" height="28" aria-hidden="true">
      <path d="M3 9h26M3 16h26M3 23h26" stroke="currentColor" strokeOpacity=".45" strokeWidth="2.4" strokeLinecap="round" />
      <circle cx="22" cy="9" r="4.4" fill="var(--hot)" /><circle cx="10" cy="16" r="4.4" fill="#fff" /><circle cx="17" cy="23" r="4.4" fill="var(--ok)" />
    </svg>
  );
}
