package com.acme.saas.platform.query;

import com.acme.saas.platform.web.ApiFailure;
import java.util.*;
import org.springframework.http.HttpStatus;

public final class QueryOptions {
  private QueryOptions() {}

  public static String order(Map<String, String> columns, String sort, String direction) {
    String column = columns.get(sort);
    String order = direction.toLowerCase(Locale.ROOT);
    if (column == null || !Set.of("asc", "desc").contains(order)) throw invalid();
    return column + " " + order + " nulls last";
  }

  public static String pattern(String query) {
    if (query == null) return "%";
    if (query.length() > 200) throw invalid();
    return "%" + query.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
  }

  public static long offset(int page, int size) {
    if (page < 0 || size < 1 || size > 100) throw invalid();
    return (long) page * size;
  }

  public static ApiFailure invalid() {
    return new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_QUERY");
  }
}
