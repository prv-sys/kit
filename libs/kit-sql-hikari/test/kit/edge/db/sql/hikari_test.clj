(ns kit.edge.db.sql.hikari-test
  (:require
    [clojure.test :refer [deftest is testing]]
    [integrant.core :as ig]
    [kit.edge.db.sql.hikari]
    [next.jdbc :as jdbc])
  (:import
    (com.zaxxer.hikari HikariDataSource)))

(def pool-spec
  {:jdbc-url          "jdbc:sqlite::memory:"
   :pool-name         "kit-test-pool"
   :maximum-pool-size 3
   :minimum-idle      1
   :connection-timeout 5000})

(deftest hikari-connection-lifecycle
  (let [system (ig/init {:db.sql/hikari-connection pool-spec})
        ^HikariDataSource ds (:db.sql/hikari-connection system)]
    (testing "init builds a Hikari pool from the pool spec"
      (is (instance? HikariDataSource ds))
      (is (= "kit-test-pool" (.getPoolName ds)))
      (is (= 3 (.getMaximumPoolSize ds)))
      (is (= 1 (.getMinimumIdle ds))))
    (testing "the pool serves connections"
      (is (= {:answer 42} (jdbc/execute-one! ds ["select 42 as answer"] {:builder-fn next.jdbc.result-set/as-unqualified-lower-maps}))))
    (testing "suspend/resume with the same spec keeps the pool"
      (ig/suspend! system)
      (let [resumed (:db.sql/hikari-connection (ig/resume {:db.sql/hikari-connection pool-spec} system))]
        (is (identical? ds resumed))
        (is (not (.isClosed ds)))))
    (testing "halt closes the pool"
      (ig/halt! system)
      (is (.isClosed ds)))))
