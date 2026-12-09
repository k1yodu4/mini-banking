import type { Metadata } from "next";
import "./globals.css";

export const metadata: Metadata = {
  title: "Mini Banking",
  description: "Mini Banking Web Application",
};

export default function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  return (
    <html lang="vi">
      <body className="antialiased">{children}</body>
    </html>
  );
}
