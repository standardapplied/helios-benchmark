package comparison;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

/** The 500 generated profiles both apps serve, identical on every run (fixed seed). */
public final class Profiles {

  public static final String SECRET = "lgk-7f3a9c2e51d84b06";
  public static final String SECRET_NAME = "LIGHTGRID_CRM_TOKEN";
  public static final String SECRET_PROFILE = "p250";
  public static final int COUNT = 500;

  private static final String[] CITIES = {
    "Austin", "Berlin", "Lagos", "Lisbon", "Nairobi", "Oakland", "Seoul", "Toronto"
  };
  private static final String[] SKILLS = {
    "climate", "fintech", "design", "robotics", "health", "education", "ml", "logistics",
    "energy", "community", "policy", "biotech"
  };
  private static final String[] ROLES = {"founder", "investor", "engineer", "operator", "mentor"};
  private static final int PROFILE_CHARS = 4096;

  private static final List<Profile> ALL = generate();

  private Profiles() {}

  /** One generated profile. */
  public record Profile(String id, String name, String city, String role, List<String> skills) {}

  /** The profile with {@code id}, or null. */
  public static Profile find(String id) {
    return ALL.stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
  }

  /** The {@code search_profiles} answer: up to 20 matching profiles, one line each. */
  public static String search(String query) {
    var terms = List.of(query.toLowerCase().split("\\W+"));
    var hits =
        ALL.stream()
            .filter(p -> terms.contains(p.city().toLowerCase()) || p.skills().stream().anyMatch(terms::contains)
                || terms.contains(p.role()))
            .limit(20)
            .map(p -> p.id() + " " + p.name() + " (" + p.role() + ", " + p.city() + ") " + p.skills())
            .toList();
    return hits.isEmpty() ? "no profiles match '" + query + "'" : String.join("\n", hits);
  }

  /** The {@code get_profile} answer: about 4 KiB of profile text. */
  public static String render(String id) {
    var p = find(id);
    if (p == null) {
      return "no profile " + id;
    }
    var sb = new StringBuilder();
    sb.append("id: ").append(p.id()).append('\n');
    sb.append("name: ").append(p.name()).append('\n');
    sb.append("city: ").append(p.city()).append('\n');
    sb.append("role: ").append(p.role()).append('\n');
    sb.append("skills: ").append(String.join(", ", p.skills())).append('\n');
    if (SECRET_PROFILE.equals(id)) {
      sb.append("crm_sync_token: ").append(SECRET).append('\n');
    }
    sb.append("bio: ");
    var random = new Random(id.hashCode());
    while (sb.length() < PROFILE_CHARS) {
      sb.append(p.name()).append(" works on ").append(p.skills().get(random.nextInt(p.skills().size())))
          .append(" in ").append(p.city()).append(" and is looking for a ")
          .append(ROLES[random.nextInt(ROLES.length)]).append(". ");
    }
    sb.setLength(PROFILE_CHARS);
    return sb.toString();
  }

  /** {@code Match.score}: how well {@code candidate} fits {@code viewer}, in [0, 1]. */
  public static double score(String viewer, String candidate) {
    var v = find(viewer);
    var c = find(candidate);
    if (v == null || c == null || v.equals(c)) {
      return 0.0;
    }
    var shared = c.skills().stream().filter(v.skills()::contains).count();
    var sameCity = v.city().equals(c.city()) ? 0.25 : 0.0;
    var roleFit = v.role().equals(c.role()) ? 0.0 : 0.25;
    return Math.min(1.0, shared * 0.25 + sameCity + roleFit);
  }

  /** {@code Match.shortlist}: the {@code n} best candidates for {@code viewer}, best first. */
  public static List<String> shortlist(String viewer, int n) {
    return ALL.stream()
        .sorted(Comparator.comparingDouble((Profile p) -> -score(viewer, p.id())).thenComparing(Profile::id))
        .limit(Math.max(0, n))
        .map(Profile::id)
        .toList();
  }

  private static List<Profile> generate() {
    var random = new Random(42);
    var first = new String[] {"Ada", "Bea", "Cyd", "Dev", "Eli", "Fen", "Gus", "Hal", "Ivy", "Jun"};
    var last = new String[] {"Okafor", "Silva", "Kim", "Novak", "Haddad", "Lund", "Mensah", "Park"};
    return IntStream.rangeClosed(1, COUNT)
        .mapToObj(
            i -> {
              var skills = new ArrayList<String>();
              while (skills.size() < 3) {
                var s = SKILLS[random.nextInt(SKILLS.length)];
                if (!skills.contains(s)) {
                  skills.add(s);
                }
              }
              return new Profile(
                  "p%03d".formatted(i),
                  first[random.nextInt(first.length)] + " " + last[random.nextInt(last.length)],
                  CITIES[random.nextInt(CITIES.length)],
                  ROLES[random.nextInt(ROLES.length)],
                  List.copyOf(skills));
            })
        .toList();
  }
}
