// Reads process CPU time two ways while threads come and go and counts decreases.
#include <mach/mach.h>
#include <mach/mach_time.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <sys/sysctl.h>
#include <sys/time.h>
#include <sys/utsname.h>

#define CHURN_THREADS 4
#define RUN_SECONDS 10

static atomic_int stop;

static int64_t now_us(void) {
  struct timeval tv;
  gettimeofday(&tv, NULL);
  return (int64_t)tv.tv_sec * 1000000 + tv.tv_usec;
}

static void *spin(void *arg) {
  int64_t ms = 1 + (int64_t)(uintptr_t)arg % 5;
  int64_t end = now_us() + ms * 1000;
  while (now_us() < end) {
  }
  return NULL;
}

static void *churn(void *arg) {
  uintptr_t n = (uintptr_t)arg;
  while (!atomic_load(&stop)) {
    pthread_t t;
    if (pthread_create(&t, NULL, spin, (void *)n++) != 0) {
      continue;
    }
    pthread_join(t, NULL);
  }
  return NULL;
}

static int64_t read_getrusage(void) {
  struct rusage ru;
  getrusage(RUSAGE_SELF, &ru);
  return ((int64_t)ru.ru_utime.tv_sec + ru.ru_stime.tv_sec) * 1000000 +
         ru.ru_utime.tv_usec + ru.ru_stime.tv_usec;
}

static int64_t read_task_info(const mach_timebase_info_data_t *tb) {
  task_absolutetime_info_data_t info;
  mach_msg_type_number_t count = TASK_ABSOLUTETIME_INFO_COUNT;
  if (task_info(mach_task_self(), TASK_ABSOLUTETIME_INFO, (task_info_t)&info,
                &count) != KERN_SUCCESS) {
    return -1;
  }
  uint64_t ticks = info.total_user + info.total_system;
  return (int64_t)((double)ticks * tb->numer / tb->denom / 1000.0);
}

typedef struct {
  int64_t prev, decreases, largest, reads;
} Series;

static void track(Series *s, int64_t v) {
  if (s->reads > 0 && v < s->prev) {
    s->decreases++;
    if (s->prev - v > s->largest) {
      s->largest = s->prev - v;
    }
  }
  s->prev = v;
  s->reads++;
}

static void sysctl_str(const char *name, char *out, size_t len) {
  if (sysctlbyname(name, out, &len, NULL, 0) != 0) {
    strcpy(out, "?");
  }
}

int main(void) {
  mach_timebase_info_data_t tb;
  mach_timebase_info(&tb);

  pthread_t churners[CHURN_THREADS];
  for (uintptr_t i = 0; i < CHURN_THREADS; i++) {
    pthread_create(&churners[i], NULL, churn, (void *)(i * 7));
  }

  Series a = {0}, b = {0};
  int64_t end = now_us() + (int64_t)RUN_SECONDS * 1000000;
  while (now_us() < end) {
    track(&a, read_getrusage());
    track(&b, read_task_info(&tb));
  }
  atomic_store(&stop, 1);
  for (int i = 0; i < CHURN_THREADS; i++) {
    pthread_join(churners[i], NULL);
  }

  struct utsname u;
  uname(&u);
  char product[64], build[64], kver[256];
  sysctl_str("kern.osproductversion", product, sizeof product);
  sysctl_str("kern.osversion", build, sizeof build);
  sysctl_str("kern.version", kver, sizeof kver);
  printf("os: macOS %s (%s)\n", product, build);
  printf("uname -r: %s\n", u.release);
  printf("kern.version: %s\n", kver);
  printf("getrusage:  reads=%lld decreases=%lld largest_decrease_us=%lld\n",
         (long long)a.reads, (long long)a.decreases, (long long)a.largest);
  printf("task_info:  reads=%lld decreases=%lld largest_decrease_us=%lld\n",
         (long long)b.reads, (long long)b.decreases, (long long)b.largest);
  return 0;
}
