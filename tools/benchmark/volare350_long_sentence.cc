// Frozen synthetic public-word chains. No personal text is read by this test.
// Build against the saved pre-change decoder for the same-input baseline.
#include "xiaohe_lattice_v2_shadow.h"
#include <algorithm>
#include <cassert>
#include <cmath>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <map>
#include <set>
#include <sstream>
#include <string>
#include <unordered_map>
#include <vector>
using namespace volare;
struct Word { const char* py; const char* text; };
static const Word words[] = {
 {"wo men","我们"},{"jin tian","今天"},{"wan shang","晚上"},{"yi qi","一起"},
 {"xue xi","学习"},{"gong zuo","工作"},{"ming tian","明天"},{"hui jia","回家"},
 {"zhun bei","准备"},{"ce shi","测试"},{"shu ru","输入"},{"fang fa","方法"},
 {"kai shi","开始"},{"jie shu","结束"},{"wen ti","问题"},{"shi jian","时间"},
 {"peng you","朋友"},{"ke yi","可以"},{"ji xu","继续"},{"xiu xi","休息"},
 {"gong si","公司"},{"xiang mu","项目"},{"tian qi","天气"},{"xiao xi","消息"}};
struct Sample {std::string id,stratum,kind,raw,expected,base;bool user=false,incomplete=false;std::vector<std::string> steps;};
static unsigned rand32(unsigned& x){x^=x<<13;x^=x>>17;x^=x<<5;return x;}
static std::vector<Sample> fixtures(){
 std::vector<Sample> out;std::set<std::string> unique;unsigned rng=3502026;XiaoheLatticeDecoder helper;
 for(int i=0;i<400;i++){
  Sample s;s.id="long_"+std::to_string(i);const int n=(i%5==2&&(i/5)%4==2&&i%9==8)?11:4+i%9;
  do {s.raw.clear();s.expected.clear();for(int j=0;j<n;j++){const auto&w=words[rand32(rng)%24];s.raw+=EncodePinyinSequenceToFlypy(w.py);s.expected+=w.text;}}while(!unique.insert(s.raw).second);
  s.base=s.raw;const int group=i%5;
  if(group==0){s.stratum="S1_CLEAN";s.kind="clean";}
  if(group==1){s.stratum="S2_NEIGHBOR";s.kind="neighbor";size_t k=(i*11)%s.raw.size();std::vector<char> near;for(char c='a';c<='z';c++){const double dist=helper.KeyDistance(s.raw[k],c);if(dist>0&&dist<=1.35)near.push_back(c);}assert(!near.empty());s.raw[k]=near[(i/5)%near.size()];}
  if(group==2){s.stratum="S3_STRUCTURAL";size_t k=(i*7)%s.raw.size();switch((i/5)%4){case 0:s.kind="omit_init";s.raw.erase(k/2*2,1);break;case 1:s.kind="omit_final";s.raw.erase(k/2*2+1,1);break;case 2:s.kind="duplicate";s.raw.insert(k,1,s.raw[k]);break;default:s.kind="swap_intra";k=k/2*2;std::swap(s.raw[k],s.raw[k+1]);}}
  if(group==3){s.stratum="S4_MULTI_ERROR";s.kind="two_omissions";s.raw.erase(s.raw.size()-3,1);s.raw.erase(1,1);}
  if(group==4){s.stratum="S5_USER";s.kind="synthetic_userdb";s.user=true;s.raw.replace(0,4,"xkif");s.base=s.raw;s.expected.replace(0,6,"星辰");}
  out.push_back(s);
 }
 for(int i=0;i<60;i++){Sample s=out[i*5];s.id="tail_"+std::to_string(i);s.stratum="S3_STRUCTURAL";s.kind="incomplete_tail";s.raw=s.base;s.raw.pop_back();s.incomplete=true;out.push_back(s);}
 for(int i=0;i<40;i++){Sample s=out[i*5];s.id="edit_"+std::to_string(i);s.stratum="S4_MULTI_ERROR";s.kind="push_pop_retype_middle";s.raw=s.base;for(size_t n=2;n<=s.base.size();n+=2)s.steps.push_back(s.base.substr(0,n));s.steps.push_back(s.base.substr(0,s.base.size()-1));s.steps.push_back(s.base);auto changed=s.base;changed[changed.size()/2]='x';s.steps.push_back(changed);s.steps.push_back(s.base);out.push_back(s);}
 for(int i=0;i<40;i++){Sample s=out[i*5];s.id="mixed_"+std::to_string(i);s.stratum="S6_ENGLISH";s.kind="mixed_guard";s.raw="GitHub"+s.base;s.expected="";out.push_back(s);}
 return out;
}
// Tests real source provenance and static unigram blending using public fixtures.
// Synthetic learned phrase is separate from all public dictionary projections.
class FixtureWordSource final:public XiaoheWordSource{
 public:FixtureWordSource(const XiaoheLexicon& l,bool user):host_(l),user_(user){}
 bool IsReady()const override{return host_.IsReady();}uint64_t VersionToken()const override{return user_?2:1;}
 size_t EstimatedMemoryBytes()const override{return host_.EstimatedMemoryBytes();}
 const std::vector<LexiconEntry>* LookupForDecoder(const std::string&p)const override{return host_.LookupForDecoder(p);}
 std::vector<WordEntryProjection> LookupProjected(const std::string&p,size_t max=8)const override{auto*r=LookupProjectedRef(p);return std::vector<WordEntryProjection>(r->begin(),r->begin()+std::min(max?max:r->size(),r->size()));}
 const std::vector<WordEntryProjection>* LookupProjectedRef(const std::string&p)const override{
  auto it=cache_.find(p);if(it!=cache_.end())return &it->second;auto rows=host_.LookupProjected(p,0);
  // Rime compiled tables expose log(raw frequency). The host lexicon already
  // normalized that frequency, so restore its scale before calibration.
  for(auto& r:rows){r.source=XiaoheWordSourceKind::kRimeStaticDict;r.source_tag="synthetic_public_static";r.raw_weight=std::log(std::max(1.0,std::exp(r.decoder_log_prob)*84200001.0-1.0));XiaoheScoreCalibrator::CalibrateProjection(r);}
  if(user_&&p=="xing chen"){WordEntryProjection u;u.text="星辰";u.pinyin=p;u.xiaohe_code="xkif";u.source=XiaoheWordSourceKind::kRimeUserDb;u.raw_weight=-1.5;u.commit_count=12;u.is_user_entry=true;u.source_tag="synthetic_userdb";XiaoheScoreCalibrator::CalibrateProjection(u);rows.insert(rows.begin(),u);}
  return &cache_.emplace(p,std::move(rows)).first->second;
 }
 private:HostWordSource host_;bool user_;mutable std::unordered_map<std::string,std::vector<WordEntryProjection>>cache_;
};
struct Metrics{int n=0,top1=0,top3=0,recall=0,guard=0,budget=0,expansions=0,candidates=0,duplicates=0,incomplete=0;std::vector<int64_t>us;};
static int64_t pct(std::vector<int64_t>a,double q){if(a.empty())return 0;std::sort(a.begin(),a.end());return a[std::min(a.size()-1,size_t(q*(a.size()-1)))];}
static void emit(const Metrics&m){std::cout<<"{\"n\":"<<m.n<<",\"top1_count\":"<<m.top1<<",\"top3_count\":"<<m.top3<<",\"candidate_recall_count\":"<<m.recall<<",\"english_guard_count\":"<<m.guard<<",\"duplicates\":"<<m.duplicates<<",\"budget_exceeded\":"<<m.budget<<",\"expansions\":"<<m.expansions<<",\"candidates\":"<<m.candidates<<",\"incomplete_top1_count\":"<<m.incomplete<<",\"p50_us\":"<<pct(m.us,.5)<<",\"p95_us\":"<<pct(m.us,.95)<<",\"p99_us\":"<<pct(m.us,.99)<<",\"max_us\":"<<pct(m.us,1)<<"}";}
static void hashadd(uint64_t&h,const std::string&s){for(unsigned char c:s){h^=c;h*=1099511628211ULL;}}
int main(int argc,char**argv){
 const int64_t budget=argc>1?std::stoll(argv[1]):12000;const std::string mode=argc>2?argv[2]:"off";const std::string path=argc>3?argv[3]:"";const int topk=argc>4?std::stoi(argv[4]):3;
 XiaoheLexicon lex;for(const auto&w:words){lex.AddWord(w.py,w.text,3000000);std::istringstream ss(w.py);std::string syl;size_t c=0;while(ss>>syl){lex.AddWord(syl,std::string(w.text+c*3,3),100000);++c;}}
 // Public homophones and overlapping phrase boundaries create rank competition.
 lex.AddWord("shi jian","实践",1100000);lex.AddWord("wen ti","文体",1400000);lex.AddWord("xiu xi","修习",1000000);lex.AddWord("xiang mu","橡木",900000);lex.AddWord("xing chen","星晨",3000000);
 lex.Finalize();FixtureWordSource ws(lex,false),uws(lex,true);XiaoheLatticeDecoder helper;ShuangpinLatticeV2ShadowDecoder d;auto cfg=d.Config();cfg.budget_micros=budget;
#ifdef VOLARE350_INCREMENTAL_HAVE_API
 cfg.word_candidates_per_span=topk;
#else
 (void)topk;
#endif
 if(argc>5)cfg.exact_pair_bonus=std::stod(argv[5]);if(argc>6)cfg.exact_override_base_margin=std::stod(argv[6]);d.SetConfig(cfg);
 auto score=d.ScoreConfig();
 if(mode=="uni"||mode=="bi"||mode=="tri")score.ngram_unigram_alpha=.12;
 if(mode=="bi"||mode=="tri")score.ngram_bigram_weight=.55;
 if(mode=="tri")score.ngram_trigram_weight=.65;
 d.SetScoreCalibrationConfig(score);
 auto model=mode=="off"?nullptr:T9NgramModel::Open(path);auto state=model?T9NgramModel::LoadState::kReady:T9NgramModel::LoadState::kUnavailable;if(mode!="off"&&!model){std::cerr<<"model unavailable\n";return 2;}
 uint64_t model_bigrams=0,model_trigrams=0;
#ifdef VOLARE350_INCREMENTAL_HAVE_API
 if(model){model_bigrams=model->Bigrams();model_trigrams=model->Trigrams();}
#endif
 auto samples=fixtures();Metrics overall;std::map<std::string,Metrics>strata,kinds,lengths;uint64_t fingerprint=1469598103934665603ULL,fixture_hash=fingerprint;int edit_steps=0,reused=0,recomputed=0;std::set<std::string>uniq;
 std::ofstream tsv(argc>7?argv[7]:"/dev/null");tsv<<"id\tstratum\tkind\traw\texpected\ttop1\trank\tbudget\tguard\n";
 for(const auto&s:samples){hashadd(fixture_hash,s.id+"|"+s.raw+"|"+s.expected);if(s.id.find("long_")==0)uniq.insert(s.base);const auto&source=s.user?uws:ws;ShadowDecodeOutputV2 r;
#ifdef VOLARE350_INCREMENTAL_HAVE_API
  std::shared_ptr<const XiaoheIncrementalCache>prev,next;
#endif
  const auto&steps=s.steps.empty()?std::vector<std::string>{s.raw}:s.steps;
  for(const auto&raw:steps){
#ifdef VOLARE350_INCREMENTAL_HAVE_API
   r=d.DecodeShadowKeys(helper,raw,source,model,state,kFuzzyNone,"",s.stratum=="S6_ENGLISH"?"GitHub项目":"",prev,&next);prev=next;reused+=r.incremental_reused_positions;recomputed+=r.incremental_recomputed_positions;
#else
   r=d.DecodeShadowKeys(helper,raw,source,model,state,kFuzzyNone,"",s.stratum=="S6_ENGLISH"?"GitHub项目":"");
#endif
   if(!s.steps.empty())edit_steps++;
  }
  int rank=-1,dup=0;std::set<std::string>texts;for(size_t k=0;k<r.candidates.size();k++){const auto&c=r.candidates[k];if(c.text==s.expected)rank=int(k);if(!texts.insert(c.text).second)dup++;std::ostringstream sf;sf<<std::setprecision(17)<<c.score.total_shadow_score;hashadd(fingerprint,s.id+"|"+c.text+"|"+c.pinyin+"|"+sf.str());}
  hashadd(fingerprint,r.english_guard_triggered?"G":"C");const std::string len=s.base.size()<=24?"13_24":"25_48";
  for(Metrics*m:{&overall,&strata[s.stratum],&kinds[s.kind],&lengths[len]}){m->n++;m->top1+=rank==0;m->top3+=rank>=0&&rank<3;m->recall+=rank>=0;m->guard+=r.english_guard_triggered;m->budget+=r.budget_exceeded;m->expansions+=r.beam_expansions;m->candidates+=int(r.candidates.size());m->duplicates+=dup;m->incomplete+=!r.candidates.empty()&&r.candidates[0].is_incomplete_tail;m->us.push_back(r.perf.total_us);}
  tsv<<s.id<<'\t'<<s.stratum<<'\t'<<s.kind<<'\t'<<s.raw<<'\t'<<s.expected<<'\t'<<(r.candidates.empty()?"":r.candidates[0].text)<<'\t'<<rank<<'\t'<<r.budget_exceeded<<'\t'<<r.english_guard_triggered<<'\n';
 }
 assert(uniq.size()==400);std::cout<<"{\"fixture_version\":3,\"fixture_fingerprint\":\""<<std::hex<<fixture_hash<<"\",\"candidate_fingerprint\":\""<<fingerprint<<std::dec<<"\",\"source\":\"synthetic_public_word_chains_with_synthetic_userdb\",\"n\":"<<samples.size()<<",\"unique_long_sentence_n\":"<<uniq.size()<<",\"incomplete_n\":60,\"edit_sequence_n\":40,\"edit_steps\":"<<edit_steps<<",\"incremental_reused_positions\":"<<reused<<",\"incremental_recomputed_positions\":"<<recomputed<<",\"budget_micros\":"<<budget<<",\"mode\":\""<<mode<<"\",\"model_words\":"<<(model?model->Words():0)<<",\"model_bigrams\":"<<model_bigrams<<",\"model_trigrams\":"<<model_trigrams<<",\"word_candidates_per_span\":"<<topk<<",\"environment\":\"macOS_arm64_host\",\"rime_metrics\":null,\"u5_metrics\":null,\"strata\":{";
 bool first=true;for(const auto&[k,v]:strata){if(!first)std::cout<<',';first=false;std::cout<<'"'<<k<<"\":";emit(v);}std::cout<<"},\"error_types\":{";first=true;for(const auto&[k,v]:kinds){if(!first)std::cout<<',';first=false;std::cout<<'"'<<k<<"\":";emit(v);}std::cout<<"},\"lengths\":{";first=true;for(const auto&[k,v]:lengths){if(!first)std::cout<<',';first=false;std::cout<<'"'<<k<<"\":";emit(v);}std::cout<<"},\"cpp_decode_metrics\":";emit(overall);std::cout<<"}\n";
}
