package tr.olgun.cepwebcam;
final class CredentialRules {
    static boolean validUser(String s){return s!=null&&s.matches("[A-Za-z0-9._-]{3,32}");}
    // Printable ASCII avoids incompatible Digest encodings and excludes whitespace.
    static boolean validPassword(String s){return s!=null&&s.length()>=12&&s.length()<=64&&s.matches("[!-~]+")&&s.matches(".*[A-Za-z].*")&&s.matches(".*[0-9].*");}
}

