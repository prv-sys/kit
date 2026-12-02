(ns kit.edge.cache.redis-test
  (:require
    [clojure.core.cache :as cache]
    [clojure.test :refer [deftest is testing use-fixtures]]
    [integrant.core :as ig]
    [kit.edge.cache.redis])
  (:import
    (java.net ServerSocket)
    (redis.embedded RedisServer)))

(def ^:dynamic *port* nil)

(defn- free-port []
  (with-open [s (ServerSocket. 0)] (.getLocalPort s)))

(use-fixtures :once
  (fn [t]
    (let [port   (free-port)
          server (doto (RedisServer. (int port)) (.start))]
      (try
        (binding [*port* port] (t))
        (finally (.stop server))))))

(defn- redis-cache []
  (:cache/redis (ig/init {:cache/redis {:conn       {:pool {} :spec {:host "127.0.0.1" :port *port*}}
                                        :key-prefix (str "kit-test-" (random-uuid))
                                        :ttl        60}})))

(deftest redis-cache-test
  (let [c (cache/miss (redis-cache) "greeting" {:val "hello"})]
    (testing "lookup"
      (is (= "hello" (cache/lookup c "greeting")))
      (is (nil? (cache/lookup c "missing")))
      (is (= :none (cache/lookup c "missing" :none))))
    (testing "has? talks to the configured connection"
      (is (true? (cache/has? c "greeting")))
      (is (false? (cache/has? c "missing"))))
    (testing "evict"
      (let [c (cache/evict c "greeting")]
        (is (false? (cache/has? c "greeting")))
        (is (= :gone (cache/lookup c "greeting" :gone)))))))
