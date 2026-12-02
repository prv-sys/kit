(ns kit-generator.requires-options-test
  "`:requires` entries written as [module-key opts] choose the feature flag of
   the required module."
  (:require
   [clojure.string :as str]
   [clojure.test :refer [deftest is testing]]
   [kit-generator.io :as io]
   [kit-generator.project :refer [project-root module-installed? prepare-project]]
   [kit.api :as kit]
   [kit.generator.modules :as modules]
   [kit.generator.modules.dependencies :as deps]))

(def module-repo-path "test/resources/modules")

(defn- logged-feature-flag [module-key]
  (:feature-flag (get (io/read-edn-safe (str project-root "/modules/install-log.edn")) module-key)))

(defn- generated? [path]
  (.exists (java.io.File. (str project-root "/" path))))

(deftest requires-entry-sets-dependency-feature-flag
  (let [kit-edn-path (prepare-project module-repo-path)]
    (is (= :done (kit/install-module :meta kit-edn-path {:feature-flag :db-postgres})))
    (testing "the dependency is installed with the declared feature"
      (is (module-installed? :db))
      (is (generated? "src/clj/myapp/db.clj"))
      (is (generated? "src/clj/myapp/db/postgres.clj")))
    (testing "the install log records the declared feature, so removal resolves it the same way"
      (is (= :postgres (logged-feature-flag :db)))
      (is (= :db-postgres (logged-feature-flag :meta))))))

(deftest declared-feature-brings-in-its-own-requires
  (let [kit-edn-path (prepare-project module-repo-path)]
    (is (= :done (kit/install-module :meta kit-edn-path {:feature-flag :db-migrations})))
    (is (= :migrations (logged-feature-flag :db)))
    (is (module-installed? :migratus))
    (is (generated? "src/clj/myapp/db/migrations/001.clj"))
    (is (generated? "src/clj/myapp/db/migratus.clj"))))

(deftest explicit-options-win-over-declared-ones
  (let [kit-edn-path (prepare-project module-repo-path)]
    (is (= :done (kit/install-module :meta kit-edn-path {:feature-flag :db-postgres
                                                          :db           {:feature-flag :migrations}})))
    (is (= :migrations (logged-feature-flag :db)))
    (is (generated? "src/clj/myapp/db/migrations/001.clj"))))

(deftest conflicting-declarations-are-rejected
  (let [kit-edn-path (prepare-project module-repo-path)
        e            (try (kit/install-module :meta kit-edn-path {:feature-flag :db-conflict})
                          nil
                          (catch clojure.lang.ExceptionInfo e e))]
    (is (some? e))
    (is (= ::deps/conflicting-requires (:error (ex-data e))))
    (is (str/includes? (ex-message e) ":db"))
    (is (not (module-installed? :meta)))
    (is (not (module-installed? :db)))))

(deftest dry-run-shows-the-declared-feature
  (let [kit-edn-path (prepare-project module-repo-path)
        out          (with-out-str (kit/install-module :meta kit-edn-path {:feature-flag :db-postgres
                                                                           :dry?         true}))]
    (is (str/includes? out ":db @postgres"))
    (is (not (module-installed? :db)))))

(deftest already-installed-dependency-with-another-feature-warns
  (let [kit-edn-path (prepare-project module-repo-path)
        _            (kit/install-module :db kit-edn-path {})
        out          (with-out-str (kit/install-module :meta kit-edn-path {:feature-flag :db-postgres}))]
    (is (str/includes? out "WARNING: Module :db is installed with feature flag :default"))
    (is (str/includes? out ":postgres"))
    (testing "the installed dependency is left alone"
      (is (not (generated? "src/clj/myapp/db/postgres.clj"))))))

(deftest immediate-dependents-understand-requires-with-options
  (let [kit-edn-path (prepare-project module-repo-path)
        ctx          (modules/load-modules (kit/read-ctx kit-edn-path) {:meta {:feature-flag :db-postgres}})]
    (is (= #{:meta} (deps/immediate-dependents ctx [:meta :db] :db)))))
