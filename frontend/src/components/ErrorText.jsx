export default function ErrorText({ children, className = '' }) {
    if (!children) return null;
    return <p role="alert" className={`text-sm text-red-700 ${className}`}>{children}</p>;
}