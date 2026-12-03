package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.Access;

/** The level an operation declares, read with no server: deny by default. */
class AccessFilterTest {
  @SuppressWarnings("unused")
  static class Operations {
    @Requires(Access.SIGNED_IN)
    void signedIn() {}

    @Requires(Access.MEMBER)
    void member() {}

    @Requires(Access.OWNER)
    void owner() {}

    void undeclared() {}
  }

  private static Method method(String name) throws NoSuchMethodException {
    return Operations.class.getDeclaredMethod(name);
  }

  @Test
  void aMethodHasTheLevelItDeclares() throws Exception {
    assertEquals(Access.SIGNED_IN, AccessFilter.levelOf(method("signedIn")));
    assertEquals(Access.MEMBER, AccessFilter.levelOf(method("member")));
    assertEquals(Access.OWNER, AccessFilter.levelOf(method("owner")));
  }

  @Test
  void aMethodWithNoDeclarationIsOwnerOnly() throws Exception {
    assertEquals(Access.OWNER, AccessFilter.levelOf(method("undeclared")));
  }
}
